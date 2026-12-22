package io.channel;

import static io.channel.Model.*;
import static io.channel.IntentClient.Action.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.*;
import java.util.regex.*;
import org.springframework.stereotype.Service;

@Service
class Queries {
    private static final Set<String> CURRENCIES = Set.of("USD", "EUR", "CAD", "GBP", "AUD");
    private static final Filters DEFAULT = new Filters(2013, 3, "USD", Channel.ALL, 5, "BOTH", "DECLINE", Channel.ALL);
    private final Analytics analytics;
    private final Access access;
    private final Store store;
    private final IntentClient client;
    private final Clock clock;

    Queries(Analytics analytics, Access access, Store store, IntentClient client, Clock clock) {
        this.analytics = analytics;
        this.access = access;
        this.store = store;
        this.client = client;
        this.clock = clock;
    }

    Answer ask(Query q) {
        long started = System.nanoTime();
        var parent = q.previousId() == null ? null : store.answer(q.previousId());
        var prior = parent == null ? DEFAULT : parent.filters();
        String text = q.question() == null ? "" : q.question().strip();
        if (text.length() > 500) throw Problem.bad("每次提问请控制在 500 字内。");
        if (q.cohort() != null && !"BOTH".equals(q.cohort()) || q.sort() != null && !"DECLINE".equals(q.sort())) {
            throw Problem.bad("榜单仅支持两期均有交易、按减少金额降序。");
        }
        var explicit = channel(text);
        if (explicit != null) access.resolve(explicit);
        if (q.channel() != null) access.resolve(q.channel());
        if (explicit != null && q.channel() != null && explicit != q.channel()) throw Problem.bad("问题和筛选器指定了不同渠道。");

        var parsed = client.extract(text);
        var slots = parsed.slots();
        var action = slots.action();
        boolean explain = contains(text, "为什么|为何|怎么了|原因|证据|明细|流失|不买|不下单|下钻");
        boolean decomposition = contains(text, "为什么|为何|怎么|拆解|构成") && contains(text, "整体|总额|总销售|增长|拆解");
        boolean draft = contains(text, "(安排|准备|创建|生成|起草|拟|给|写).*(回访|跟进|草稿)|回访(第|草稿)|跟进第");
        if (decomposition) action = QUERY;
        else if (explain || draft) action = draft ? DRAFT : EXPLAIN;
        else if (text.isBlank() || explicit != null || contains(text, "前|排名|排行|下降|降额|减少|同比|两期|两季|销售额|经营|整体|季度|增长|回访哪|换成|切换|Q[1-4]|TOP|USD|EUR|AUD|CAD|GBP")) {
            action = QUERY;
        }
        String quarterText = group(text, "(?:第?([一二三四1-9])季度|Q([1-9]))");
        String yearText = group(text, "(20\\d{2})(?=\\s*(?:年|Q|第))");
        int year = first(q.year(), number(yearText), prior.year());
        int quarter = first(q.quarter(), number(quarterText), prior.quarter());
        String currency = first(q.currency(), currency(text), prior.currency()).toUpperCase(Locale.ROOT);
        // A follow-up about a rank must refer to the same list. Treat the model as a parser, not authority.
        boolean focusedTurn = action == DRAFT || action == EXPLAIN;
        var channel = access.resolve(first(q.channel(), explicit, focusedTurn ? null : slots.channel(), prior.channel()));
        Integer top = number(group(text, "(?:前|TOP)\\s*([0-9]{1,6}|[一二三四五六七八九十两])"));
        int limit = first(q.limit(), top, focusedTurn || explicit != null ? null : slots.limit(), prior.limit());
        if (year < 2012 || year > 2013 || quarter < 1 || quarter > 4 || year == 2013 && quarter == 4) {
            throw Problem.bad("请选择 2012 年一至四季度或 2013 年一至三季度，其他季度没有完整同比数据。");
        }
        if (limit < 1 || limit > 100) throw Problem.bad("排名条数须在 1 到 100 之间。");
        if (!CURRENCIES.contains(currency)) throw Problem.bad("样例币种支持 USD、CAD、EUR、GBP 和 AUD，不进行汇率换算。");
        var f = new Filters(year, quarter, currency, channel, limit, "BOTH", "DECLINE", access.scope());
        String title = text.isBlank() ? f.channel().label + "按减少金额排前 " + limit + " 名" : text;

        boolean vague = contains(text, "老客|老经销商|原有客户") && q.cohort() == null
                && !contains(text, "两(期|季)|共同|连续");
        if (vague || contains(text, "历史上|曾经买|历史客户")) {
            return clarify(q, f, title, "老客户是指历史上买过，还是两个季度都下过单？当前可按 " +
                period(f) + "、两期均有交易的经销商统计。请确认口径。", parsed.trace(), started);
        }
        boolean unsupported = contains(text, "环比|上个月|本月|去年|今年|降幅排|百分比排|按比例|按降幅|按增长|按增额|流失率|毛利|利润");
        boolean unknownChannel = contains(text, "只看|仅看") && explicit == null && slots.channel() == null
                && currency(text) == null && quarterText == null && yearText == null;
        if (unsupported || unknownChannel) {
            return clarify(q, f, title, "此样例仅支持按季度同比、按减少金额排序。可选择专业自行车店、增值经销商或仓储经销商。", parsed.trace(), started);
        }
        if (action == CLARIFY || action == null) {
            return clarify(q, f, title, "请说明要看的渠道或销售变化，例如“按减少金额排前五”。", parsed.trace(), started);
        }
        var report = analytics.run(f);
        var s = report.summary();
        Integer key = null;
        String status = action.name();
        String message;
        if (s.lines() == 0) {
            status = "EMPTY";
            message = "该范围两期都没有订单。请更换渠道、季度或币种。";
        } else if (decomposition) {
            message = "仅本期交易贡献 " + money(s.currentOnly()) + "，仅上期交易减少 " + money(s.priorOnly())
                + "，共同客户变动 " + money(s.commonChange()) + "，合计净变化 " + money(s.change()) + " " + currency
                + "。仅凭交易不能判断客户新增或流失。";
        } else if (focusedTurn) {
            int index = first(number(group(text, "第\\s*([0-9]{1,4}|[一二三四五六七八九十两])")), 1);
            var id = number(group(text, "(?:#|经销商|客户)\\s*(\\d{1,6})"));
            var focused = report.ranking().stream().filter(r -> id != null ? r.resellerKey() == id : r.rank() == index)
                    .findFirst().orElseThrow(() -> Problem.bad("客户不在当前榜单，请先扩大排名条数或调整筛选。"));
            key = focused.resellerKey();
            message = focused.name() + "（#" + key + "）两期均有购买，订单数从 " + focused.previousOrders() +
                " 笔变为 " + focused.currentOrders() + " 笔，销售额减少 " + money(focused.decline()) + " " + currency +
                "。现有交易不能证明客户流失。建议回访核实补货节奏和库存情况。";
            if (action == DRAFT) message += " 请核对经销商、负责人和日期，确认前不会写入模拟 CRM。";
        } else {
            message = f.channel().label + "销售额" + percentage(s.yoy()) + "。两期均下单的 " + s.commonCount() +
                " 家经销商销售额" + percentage(s.commonYoy()) + "，其中 " + s.declining() + " 家销售额下降。";
            if (!report.ranking().isEmpty()) {
                var lead = report.ranking().get(0);
                message += "按减少金额重排，首位为 " + lead.name() + "（#" + lead.resellerKey() + "），减少 " +
                        money(lead.decline()) + " " + currency + "。";
            }
        }
        var a = new Answer(status, Store.id(), q.previousId(), title, message, f, s, report.ranking(),
                report.monthly(), Remote.elapsed(started), clock.instant(), key, parsed.trace());
        if (key != null) analytics.evidence(a, key);
        store.save(a);
        return a;
    }

    private Answer clarify(Query q, Filters f, String title, String why, Intent trace, long start) {
        var a = new Answer("CLARIFY", Store.id(), q.previousId(), title, why, f, null, List.of(), List.of(),
            Remote.elapsed(start), clock.instant(), null, trace);
        store.save(a);
        return a;
    }

    private static String period(Filters f) {
        return "%d 年第 %d 季度与 %d 年同期、%s".formatted(f.year(), f.quarter(), f.year() - 1, f.currency());
    }

    private static String percentage(BigDecimal n) {
        if (n == null) return "上期基数为零，无法计算同比";
        return n.signum() == 0 ? "与上期持平" : "同比" + (n.signum() > 0 ? "增长 " : "下降 ") + n.abs() + "%";
    }

    private static String money(BigDecimal n) { return String.format(Locale.US, "%,.2f", n); }

    private static Channel channel(String t) {
        var found = new LinkedHashSet<Channel>();
        if (contains(t, "全渠道|所有渠道|全部渠道|不限渠道|取消渠道|恢复全部|^全部$|^ALL$")) found.add(Channel.ALL);
        if (contains(t, "自行车|单车|BIKE")) found.add(Channel.BIKE);
        if (contains(t, "增值|\\bVAR\\b|VALUE ADDED")) found.add(Channel.VAR);
        if (contains(t, "仓储|仓库|仓店|WAREHOUSE")) found.add(Channel.WAREHOUSE);
        if (found.size() > 1) throw Problem.bad("一次请选择一个渠道，或选择全渠道。");
        return found.stream().findFirst().orElse(null);
    }

    private static String currency(String t) {
        String code = group(t, "(USD|CAD|GBP|AUD|EUR|CNY|RMB|JPY|HKD|人民币|日元|港币|美元|美金|英镑|欧元|加元|澳元)");
        if (code == null) return null;
        return switch (code) {
            case "美元", "美金" -> "USD";
            case "英镑" -> "GBP";
            case "欧元" -> "EUR";
            case "加元" -> "CAD";
            case "澳元" -> "AUD";
            default -> code;
        };
    }

    private static boolean contains(String t, String pattern) {
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(t).find();
    }

    private static String group(String t, String regex) {
        var m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(t);
        if (!m.find()) return null;
        for (int i = 1; i <= m.groupCount(); i++) if (m.group(i) != null) return m.group(i);
        return null;
    }

    private static Integer number(String n) {
        if (n == null) return null;
        if ("两".equals(n)) return 2;
        int value = "〇一二三四五六七八九十".indexOf(n);
        return value < 0 ? Integer.parseInt(n) : value;
    }

    @SafeVarargs private static <T> T first(T... choices) {
        for (var c : choices) if (c != null) return c;
        throw new IllegalStateException("No default option");
    }
}
