package io.channel;

import static io.channel.IntentClient.Action.*;
import static io.channel.Model.*;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Turns a typed request, a parent snapshot and an optional untrusted proposal into a reproducible plan. */
@Component
class Planner {
    record Decision(Plan plan, IntentClient.Action action, Integer rank, Integer dealer,
                    boolean pronoun, boolean breakdown, String clarification, List<String> reasons) {}
    private static final String NUMBER = "[0-9]{1,6}|一百|[一二两三四五六七八九]?十[一二三四五六七八九]?|[一二两三四五六七八九]";
    private static final String CUSTOMER_ID="(?:#|经销商|客户|编号)\\s*#?\\s*([0-9]{1,8})(?![0-9])";
    private static final Set<String> CURRENCIES=Set.of("USD","CAD","GBP","EUR","AUD");
    private final Access access;

    Planner(Access access) { this.access=access; }

    String text(Query q) {
        String text=q.question()==null?"":Normalizer.normalize(q.question(),Normalizer.Form.NFKC).strip();
        if (text.length()>500) throw Problem.bad("每次提问请控制在 500 字内。");
        if (q.cohort()!=null && !"BOTH".equals(q.cohort())) throw Problem.bad("仅支持两期均有交易的人群。");
        if (q.channel()!=null) access.resolve(q.channel());
        var requested=channel(text);
        if(requested!=null) access.resolve(requested);
        if(q.channel()!=null && requested!=null && q.channel()!=requested) throw Problem.bad("渠道条件互相矛盾。");
        return text;
    }

    Decision decide(Query q, Answer parent, IntentClient.Slots slots) {
        var t=text(q);
        var reasons=new ArrayList<String>();
        var f=parent==null?new Filters(2013,3,"USD",access.scope(),5,"BOTH","DECLINE",access.scope()):parent.filters();
        var inherited=parent==null?null:parent.plan();
        var base=inherited==null?Metric.parse(f.sort()).compile(f,Basis.YOY,BigDecimal.ZERO):inherited;
        reasons.add(parent==null?"使用完整季度的演示默认值":"继承已授权的上轮查询条件");
        Integer explicitRank=rank(t);
        var ids=Pattern.compile(CUSTOMER_ID).matcher(t).results().map(m->number(m.group(1))).distinct().toList();
        Integer explicitId=ids.isEmpty()?null:ids.get(0);
        Integer rank=choose(q.rank(),explicitRank,"名次");
        Integer dealer=choose(q.resellerKey(),explicitId,"客户编号");
        var explicitChannel=channel(t);
        boolean pronoun=has(t,"这(一)?(家|位|个|名)|该(客|经销|店)|它|他家|刚才那|上面那|那(家|位|个)|刚才的客户|刚刚的客户");
        boolean breakdown=has(t,"归因|拆解|构成|件均|单均|客单价|件数|平均每件|每单金额|每件金额|为什么.*(整体|总额|增长)|整体.*为什么");
        boolean asksDraft=has(t,"(给|为|帮|替|想|安排|添加|准备|创建|生成|起草|拟|约|写|做|建).{0,28}(回访|跟进|草稿|待办)|回访(第|草稿|这|那|客户|#)|跟进(第|这|那)|^(回访|跟进)[。！!]*$");
        boolean reference=rank!=null || dealer!=null || pronoun;
        boolean asksEvidence=has(t,"明细|查证|证据|交易记录|不买|流失|不下单|下钻|为什么|为何|原因|怎么了|展开|看看订单|订单详情|下单少");
        boolean entity=asksDraft || (asksEvidence && (!breakdown || reference)) || reference;
        var supplied=q.sort()==null?null:Metric.parse(q.sort());
        var requested=choose(q.metric(),supplied,"指标");
        var textMetric=metric(t,base.metric(),entity);
        var explicitMetric=choose(requested,textMetric,"指标");
        var explicitLimit=choose(q.limit(),limit(t),"条数");
        var currency=choose(q.currency()==null?null:q.currency().toUpperCase(Locale.ROOT),currency(t),"币种");
        var statedBasis=has(t,"环比|(?:和|与|相比|对比)(?:上|前)一?个?季")?Basis.QOQ:has(t,"同比|上年同期|去年同期")?Basis.YOY:null;
        var basis=choose(q.basis(),statedBasis,"比较方式");
        boolean hasScope=explicitChannel!=null || q.channel()!=null;
        boolean follow=entity && !hasScope && explicitMetric==null && explicitLimit==null;
        boolean modelOnly=!t.isBlank() && !follow && !hasScope && explicitMetric==null && explicitLimit==null
                && currency==null && basis==null && !breakdown && !has(t,"不变|保持|照旧|沿用|保留|两期|季度|[上下前后]季|Q[1-4]|门槛|基数|基期|上期");
        var channel=first(q.channel(),explicitChannel,modelOnly?slots.channel():null,f.channel());
        var effective=access.resolve(channel);
        if(channel!=effective) reasons.add("全渠道受账号授权限制，实际为"+effective.label);
        var metric=first(explicitMetric,modelOnly?slots.metric():null,base.metric());
        int count=first(explicitLimit,modelOnly?slots.limit():null,f.limit());
        basis=first(basis,modelOnly?slots.basis():null,base.basis());
        if (count<1 || count>100) throw Problem.bad("排名条数须在 1 到 100 之间。");
        String unit=first(currency,f.currency());
        if (!CURRENCIES.contains(unit)) throw Problem.bad("仅支持 USD、CAD、EUR、GBP 和 AUD。");
        Integer year=choose(q.year(),number(group(t,"(20\\d{2})(?=\\s*(?:年|Q|第))")),"年份");
        Integer quarter=choose(q.quarter(),number(group(t,"(?:(?<![上下前后])第?([一二三四0-9])季度|Q([0-9]))")),"季度");
        LocalDate relative=base.start();
        if (!has(t,"上年同期|去年同期|(?:相比|对比|与|和)(?:上|前)一?个?季")) {
            if(has(t,"上(?:一)?个?季|前一季")) relative=relative.minusMonths(3);
            if(has(t,"下(?:一)?个?季|后一季")) relative=relative.plusMonths(3);
        }
        BigDecimal threshold=threshold(t,q.minBase(),base.minBase());
        var filters=new Filters(first(year,relative.getYear()),first(quarter,(relative.getMonthValue()-1)/3+1),
                unit,effective,count,"BOTH",metric.name(),access.scope());
        var plan=metric.compile(filters,basis,threshold);
        boolean changed=!base.equals(plan);
        if (changed) reasons.add("筛选、基期、排序或条数变化，清空焦点并重新排名");
        if (slots.channel()!=null && slots.channel()!=channel) reasons.add("渠道提议被原文或已绑定范围覆盖");
        if (slots.metric()!=null && slots.metric()!=metric) reasons.add("指标提议被原文或上轮口径覆盖");
        if (slots.limit()!=null && slots.limit()!=count) reasons.add("条数提议与原文或原榜条数不同，未采用");
        if (slots.rank()!=null && !slots.rank().equals(rank)) reasons.add("模型名次没有对应原文，禁止据此选择客户");
        if (modelOnly && slots.action()!=null) reasons.add("使用通过字段校验的模型补充提议");
        if (explicitLimit!=null) reasons.add("识别到展示数量 "+count+"，与客户名次分开处理");
        var action=asksDraft?DRAFT:entity?EXPLAIN:QUERY;
        String why=null;
        boolean recognized=hasScope || explicitMetric!=null || explicitLimit!=null || entity || breakdown || currency!=null
                || year!=null || quarter!=null || q.minBase()!=null || statedBasis!=null || changed
                || has(t,"排名|排行|整体|销售额|经营|共同|两期|两季|季度|增长|回访哪|保留|保持|上一季|下一季");
        if (!recognized && !t.isBlank()) {
            if(slots.action()==QUERY) action=QUERY;
            else if(slots.action()==EXPLAIN) action=EXPLAIN;
            else why="请说明要看的渠道、排名指标或具体客户。";
        }
        if (has(t,"老客|老经销商|原有客户|历史客户|曾经买|历史上") && q.cohort()==null && !has(t,"两(期|季)|共同|连续"))
            why="老客户指历史上买过，还是两个季度均有订单？可按 "+period(plan)+"、"+unit+" 的共同客户分析，请确认。";
        if (has(t,"今年|本月|上个月|今天|本周|昨天|上周|下个月|去年(?!同期)|利润|毛利|净利|流失率|直营|网店|电商|线上店|网上|退货|销售预测|按地区|地区|区域|按城市|华东|华北|华南|华中|省份|库存量|折扣率"))
            why="样例只支持完整季度、授权经销渠道及已定义指标，请选择季度、渠道和销售或订单变化口径。";
        String otherRates=t.replaceAll("(?:销售额?|金额|业绩)?(?:增长|下降|减少|增加|同比|环比)率","")
                .replaceAll("百分率|变化率|变动率","");
        if (has(otherRates,"[\\p{IsHan}A-Za-z]率|成本|费用|预算|折扣|投诉|满意度|转化|复购|客诉|退款|回款|毛利|毛额|净额|支出|应收|收款|欠款|结算|逾期|库存|周转|营收预测|销量|发货量|成交量|总价排名|客户数|时长|时效|耗时|用时|交付|交期|运费|配送|缺货|合约|工单|评分|客流|人数|获客|转介绍|售后|达标|付款周期")
                && has(t,"变化|分析|增长|下降|减少|降低|增加|上升|下跌|跌幅|涨幅|降|增|排行|排名|前|最多|最高|最低|最少|按|Top"))
            why="该指标没有可核验的数据或口径。可按销售增减额、销售增减幅或订单增减笔数排名。";
        if (has(t,"只看|仅看|只列|限定为|换成") && explicitChannel==null && currency==null && explicitMetric==null &&
                explicitLimit==null && !changed && year==null && quarter==null && !reference)
            why="没有识别出所需范围，请选择一个授权渠道或季度。";
        if (has(t,"降幅|跌幅") && has(t,"降额|减少金额") && !has(t,"改|换|不看|不要|切到|再按|而非"))
            why="减少金额和下降比例是两种排名。请先选择其中一个。";
        if (has(t,"同比") && has(t,"环比")) why="一次只比较一个基期，请选择同比或环比。";
        if (has(t,"按.*(件数|客单价|单价|每单金额|平均金额).*(排|前)|升序|从低到高|最小的|倒数|订单(笔数|数量|数).*(百分比|降幅|增幅)|不(要|用|必|需).*(回访|跟进)|取消回访"))
            why="暂不执行此排序或回访操作，请明确选择支持的指标和客户。";
        if (has(t,"(订单笔数|订单数|订单量|订单数量|订单变化|笔数变化)") && textMetric==null && !entity && !breakdown && requested==null)
            why="希望查看订单减少还是增加的客户？请选择方向。";
        boolean ranked=explicitLimit!=null || has(t,"榜|排|最多|最少|前\\s*(?:"+NUMBER+")|最高|最低|TOP");
        if (ranked && (has(t,"件数|单价|件均|单均|客单价|每件|每单|销售数量|发货数量|商品数量|SKU")
                || has(t,"(?:订单(量|数|笔)|单量|笔数|下单次数).*(?:率|幅|百分比|比例)")))
            why="该排序口径暂不可用。可选择销售增减额、增减幅或订单增减笔数。";
        if (has(t,"(?:增长|增加|上升|增幅|增额)(?:和|与|及|、|或)(?:下降|减少|降幅|降额)|(?:下降|减少|降幅|降额)(?:和|与|及|、|或)(?:增长|增加|上升|增幅|增额)"))
            why="一次仅支持一种变化方向。请先选择增加或减少。";
        if (ids.size()>1 || has(t,"(?:#|经销商|客户|编号)\\s*#?\\s*\\d+\\s*(?:、|和|及|与|,)\\s*#?\\d+|(?:两|几|多)家客户.{0,6}(订单|证据|回访|明细)|第\\s*(?:"+NUMBER+")\\s*(?:、|和|及|与)\\s*第?(?:"+NUMBER+")")
                || has(t,"第(?:"+NUMBER+")(名|家|位|个).*(第(?:"+NUMBER+")|和第|与第|及第|、)|这几家|这两家|他们|所有客户.*回访"))
            why="每次只能选择一家客户，请指明唯一的名次或经销商编号。";
        if ((action==DRAFT || action==EXPLAIN) && rank==null && dealer==null &&
            (!pronoun || parent==null || parent.focusKey()==null || changed))
            why="没有唯一可沿用的客户。请在当前榜单选择经销商，或明确说第几名。";
        if (why!=null) {
            action=CLARIFY;
            reasons.add(why);
            // A rejected change must not silently become the next turn's starting point.
            plan=base;
        }
        if(slots.action()!=null && slots.action()!=action) reasons.add("意图提议 "+slots.action()+" 经原文与焦点校验改为 "+action);
        return new Decision(plan,action,rank,dealer,pronoun,breakdown,why,List.copyOf(reasons));
    }

    static String period(Plan p) {
        return quarterLabel(p.start())+" 对比 "+quarterLabel(p.priorStart());
    }

    static String quarterLabel(LocalDate date) {
        return date.getYear()+" Q"+((date.getMonthValue()-1)/3+1);
    }

    private static Metric metric(String text,Metric prior,boolean entity) {
        var t=text.replaceAll("(?:不要|不看|不按|不是|而非)(?:销售额|降额|降幅|增额|增幅|金额|订单量|订单数|百分比|绝对值)","")
                .replaceAll("上期(?:销售额|金额)?(?:不低于|至少|大于等于|达到|>=).*?(?:[,，。]|$)","");
        boolean orders=has(t,"订单(量|数|笔|的数量|的笔数)|单量|笔数|少了几单|订单减少|订单增加|下单次数|成交笔数");
        boolean rate=has(t,"降幅|增幅|跌幅|涨幅|百分比|比例|相对降|相对跌|相对增|同比率|增长率|下降率|减少率|降速|涨得最快");
        boolean up=has(t,"增加|新增金额|上升|增长|更多|增额|增幅|涨|提升|最多增加|正增长|上扬");
        boolean down=has(t,"减少|降|下滑|缩减|跌|下跌|变少|缩水|负增长|少了几单|流失金额");
        if(entity && !has(t,"按|改|排|换成|切换|降幅|增幅|增额|降额")) return null;
        if (orders && (up || down)) return up && !down?Metric.ORDER_GROWTH:Metric.ORDER_DECLINE;
        if(rate) return (up && !down || !up && !down && prior.up())?Metric.GROWTH_RATE:Metric.DECLINE_RATE;
        if(up && !down) return Metric.GROWTH;
        if(down && !has(t,"整体|为什么|为何|原因")) return Metric.DECLINE;
        if(has(t,"绝对金额|绝对值|改按金额|改成金额")) return prior.up()?Metric.GROWTH:Metric.DECLINE;
        return null;
    }

    private static BigDecimal threshold(String t,BigDecimal explicit,BigDecimal inherited) {
        if (explicit!=null) return explicit;
        if(has(t,"取消门槛|去掉门槛|不设门槛|不限基数")) return BigDecimal.ZERO;
        var matcher=Pattern.compile("(?:基期|上期|基数|门槛)(?:销售额|金额)?(?:不低于|至少|大于等于|达到|>=|为)?\\s*([0-9]+(?:\\.[0-9]+)?|"+NUMBER+")([万千]?)").matcher(t);
        if(!matcher.find()) return inherited;
        int scale=switch(matcher.group(2)){case "万"->4;case "千"->3;default->0;};
        String amount=matcher.group(1);
        return (Character.isDigit(amount.charAt(0))?new BigDecimal(amount):BigDecimal.valueOf(number(amount))).movePointRight(scale);
    }

    private static Integer rank(String t) {
        if(has(t,"头一(名|家|位)|首(位|名|家)|榜首|冠军|排在最前")) return 1;
        return number(group(t,"第\\s*("+NUMBER+")\\s*(?:名|家|位|个|[，,。？?]|$)"));
    }

    private static Integer limit(String t) {
        String stripped=t.replaceAll("第\\s*(?:"+NUMBER+")\\s*[名家位个]","")
                .replaceAll("(头一|首)[名家位]","").replaceAll("同一[家位]","").replaceAll("这[两二]家","");
        Integer n=number(group(stripped,"(?:前(?:面(?:的)?)?|TOP|缩到|缩至|限制为|增至|扩至)\\s*("+NUMBER+")"));
        return n!=null?n:number(group(stripped,"("+NUMBER+")\\s*(?:家|位|名|条|个名额|个经销商|个客户|个位置)"));
    }

    private static Channel channel(String t) {
        var matches=new LinkedHashSet<Channel>();
        if(has(t,"全渠道|所有渠道|全部渠道|不限渠道|跨渠道|恢复全部|不分渠道|(?:去掉|取消|清除|解除|放开)(?:所有|原有|对)?渠道|^全部$|^ALL$")) matches.add(Channel.ALL);
        if(has(t,"自行车|单车|BIKE")) matches.add(Channel.BIKE);
        if(has(t,"增值|VAR|VALUE ADDED")) matches.add(Channel.VAR);
        if(has(t,"仓储|仓库|仓店|WAREHOUSE")) matches.add(Channel.WAREHOUSE);
        if(matches.size()>1) throw Problem.bad("一次仅可选择一个渠道，或选择全渠道。");
        return matches.stream().findFirst().orElse(null);
    }

    private static String currency(String t) {
        String code=group(t,"(USD|CAD|GBP|AUD|EUR|CNY|RMB|JPY|HKD|人民币|日元|港币|美元|美金|英镑|欧元|加元|澳元)");
        if(code==null) return null;
        return switch(code) {
            case "美元","美金"->"USD"; case "英镑"->"GBP"; case "欧元"->"EUR";
            case "加元"->"CAD"; case "澳元"->"AUD"; default->code.toUpperCase(Locale.ROOT);
        };
    }

    private static boolean has(String text,String pattern) {
        return Pattern.compile(pattern,Pattern.CASE_INSENSITIVE).matcher(text).find();
    }

    private static String group(String t,String pattern) {
        var m=Pattern.compile(pattern,Pattern.CASE_INSENSITIVE).matcher(t);
        if(!m.find()) return null;
        for(int i=1;i<=m.groupCount();i++) if(m.group(i)!=null) return m.group(i);
        return null;
    }

    private static Integer number(String n) {
        if(n==null) return null;
        if(n.equals("一百")) return 100;
        if(n.contains("十")) {
            String[] pair=n.split("十",-1);
            return (pair[0].isEmpty()?1:number(pair[0]))*10+(pair[1].isEmpty()?0:number(pair[1]));
        }
        if(n.equals("两")) return 2;
        int index="〇一二三四五六七八九".indexOf(n);
        return index<0?Integer.parseInt(n):index;
    }

    private static <T> T choose(T input,T detected,String field) {
        if(input!=null && detected!=null && !input.equals(detected)) throw Problem.bad(field+"条件不一致。");
        return input!=null?input:detected;
    }

    @SafeVarargs private static <T> T first(T... choices) {
        for(var v:choices) if(v!=null) return v;
        throw new IllegalStateException("Missing default");
    }
}
