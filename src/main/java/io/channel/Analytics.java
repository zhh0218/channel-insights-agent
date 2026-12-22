package io.channel;

import static io.channel.Model.*;
import static java.math.BigDecimal.ZERO;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class Analytics {
    private final NamedParameterJdbcTemplate db;
    private final Access access;
    private final String dealersSql, monthsSql, evidenceSql;

    Analytics(SalesView sales, Access access) throws IOException {
        this.db = sales.jdbc();
        this.access = access;
        dealersSql = sql("dealers");
        monthsSql = sql("months");
        evidenceSql = sql("evidence");
    }

    private String sql(String file) throws IOException {
        return new ClassPathResource("sql/" + file + ".sql").getContentAsString(StandardCharsets.UTF_8);
    }

    private Map<String, Object> params(Plan plan) {
        var f=plan.filters();
        access.check(f);
        List<Channel> channels = f.channel() == Channel.ALL ? access.allowed() : List.of(f.channel());
        var p = new HashMap<String, Object>();
        p.put("start", dayKey(plan.start()));
        p.put("finish", dayKey(plan.end()));
        p.put("prior", dayKey(plan.priorStart()));
        p.put("priorEnd", dayKey(plan.priorEnd()));
        p.put("firstMonth", f.firstMonth());
        p.put("minBase", plan.minBase());
        p.put("channels", channels.stream().map(Enum::name).toList());
        p.put("currency", f.currency());
        return p;
    }

    private int dayKey(LocalDate d) {
        return Integer.parseInt(DateTimeFormatter.BASIC_ISO_DATE.format(d));
    }

    static BigDecimal yoy(BigDecimal prior, BigDecimal current) {
        if (prior.signum() == 0) return null;
        return current.subtract(prior).movePointRight(2).divide(prior, 2, RoundingMode.HALF_UP);
    }

    Report run(Filters f) {
        return run(Metric.parse(f.sort()).compile(f,Basis.YOY,ZERO));
    }

    Report run(Plan plan) {
        Filters f=plan.filters();
        Metric metric=plan.metric();
        var args = params(plan);
        var totals = new Totals();
        db.query(metric.sql(dealersSql), args, rs -> {
            var old = rs.getBigDecimal("old_amount");
            var now = rs.getBigDecimal("new_amount");
            int oldOrders = rs.getInt("old_orders"), newOrders = rs.getInt("new_orders");
            int oldUnits=rs.getInt("old_units"), newUnits=rs.getInt("new_units");
            totals.add(rs.getInt("lines"), oldOrders, newOrders, oldUnits, newUnits, old, now);
            var computed=rs.getBigDecimal("rank_score");
            if (metric.rate() && oldOrders>0 && newOrders>0 && old.signum()==0) totals.excludedZeroBase++;
            if (computed != null && computed.signum()>0 && ++totals.eligible <= f.limit()) {
                BigDecimal score=metric.score(old,now,oldOrders,newOrders);
                if (score==null || computed.setScale(score.scale(), RoundingMode.HALF_UP).compareTo(score)!=0)
                    throw Problem.mismatch();
                totals.top.add(new Ranked(totals.eligible, rs.getInt("dealer"), rs.getString("dealer_name"),
                    Channel.valueOf(rs.getString("channel")), old, now, old.subtract(now), yoy(old, now),
                    oldOrders, newOrders, oldUnits, newUnits, score));
            }
        });
        // Independent window aggregation ties the visible chart to the cohort even in sparse months.
        var months = new TreeMap<Integer, Month>();
        for (int m = f.firstMonth(); m < f.firstMonth() + 3; m++) {
            months.put(m, new Month(m, ZERO, ZERO, ZERO, ZERO));
        }
        db.query(monthsSql, args, rs -> {
            int month = rs.getInt("month_no");
            months.put(month, new Month(month, rs.getBigDecimal("old_amount"), rs.getBigDecimal("new_amount"),
                rs.getBigDecimal("old_common"), rs.getBigDecimal("new_common")));
        });
        var summary = totals.summary();
        var monthly = List.copyOf(months.values());
        verify(summary, monthly);
        return new Report(summary, List.copyOf(totals.top), monthly, attribution(totals.oldOrders, totals.newOrders,
                totals.oldUnits, totals.newUnits, totals.commonPrevious, totals.commonCurrent), totals.eligible, totals.excludedZeroBase);
    }

    static void verify(Summary s, List<Month> monthly) {
        if (monthly.size() != 3 || s.currentOnly().subtract(s.priorOnly()).add(s.commonChange()).compareTo(s.change()) != 0
            || sum(monthly, Month::previous).compareTo(s.previous()) != 0
            || sum(monthly, Month::current).compareTo(s.current()) != 0
            || sum(monthly, Month::commonPrevious).compareTo(s.commonPrevious()) != 0
            || sum(monthly, Month::commonCurrent).compareTo(s.commonCurrent()) != 0) throw Problem.mismatch();
    }

    private static BigDecimal sum(List<Month> months, Function<Month, BigDecimal> value) {
        return months.stream().map(value).reduce(ZERO, BigDecimal::add);
    }

    void recheck(Answer a) {
        if (a.plan()==null || a.trace()==null || !SalesView.TSV_SHA256.equals(a.trace().dataset())) throw Problem.mismatch();
        var expected=Metric.parse(a.filters().sort()).compile(a.filters(),a.plan().basis(),a.plan().minBase());
        if (!expected.equals(a.plan())) throw Problem.mismatch();
        if (!matches(a,run(expected))) throw Problem.mismatch();
    }

    static boolean matches(Answer a, Report live) {
        return live.summary().equals(a.summary()) && live.ranking().equals(a.ranking()) &&
               live.monthly().equals(a.monthly()) && live.attribution().equals(a.attribution()) &&
               live.eligibleCount()==a.eligibleCount() && live.excludedZeroBase()==a.excludedZeroBase();
    }

    Evidence evidence(Answer a, int key) {
        if (a.plan()==null) throw Problem.conflict("旧版快照需按当前指标重新查询。");
        if (a.focusKey()!=null && a.focusKey()!=key) throw Problem.conflict("客户与本轮焦点不一致，请明确重新选择。");
        var args = params(a.plan());
        var r = a.ranking().stream().filter(row -> row.resellerKey() == key).findFirst().orElseThrow(Problem::missing);
        args.put("dealer", key);
        var lines = db.query(evidenceSql, args, (rs, n) -> new Line(
            LocalDate.parse(rs.getString(1), DateTimeFormatter.BASIC_ISO_DATE), rs.getString(2),
            rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getBigDecimal(6)));
        checkPeriod(lines, a.plan().priorStart(), r.previous(), r.previousOrders(), r.previousUnits());
        checkPeriod(lines, a.plan().start(), r.current(), r.currentOrders(), r.currentUnits());
        var score=a.plan().metric().score(r.previous(),r.current(),r.previousOrders(),r.currentOrders());
        if (!r.decline().equals(r.previous().subtract(r.current())) || !r.score().equals(score)) throw Problem.mismatch();
        return new Evidence(a.queryId(), r, a.filters(), lines, "AdventureWorksDW · FactResellerSales",
                SalesView.TSV_SHA256, true, attribution(r.previousOrders(), r.currentOrders(), r.previousUnits(),
                r.currentUnits(), r.previous(), r.current()), a.plan());
    }

    private void checkPeriod(List<Line> lines, LocalDate start, BigDecimal amount, int orders, int units) {
        var period = lines.stream().filter(l -> !l.date().isBefore(start) && l.date().isBefore(start.plusMonths(3))).toList();
        if (period.isEmpty() || period.stream().map(Line::amount).reduce(ZERO, BigDecimal::add).compareTo(amount) != 0
            || period.stream().map(Line::orderId).distinct().count() != orders
            || period.stream().mapToInt(Line::units).sum()!=units) throw Problem.mismatch();
    }

    private static BigDecimal average(BigDecimal sum,int count,int scale) {
        return count==0 ? null : sum.divide(BigDecimal.valueOf(count),scale,RoundingMode.HALF_UP);
    }

    private static BigDecimal averageChange(BigDecimal a,int n,BigDecimal b,int m) {
        if(n==0 || m==0) return null;
        return yoy(a.multiply(BigDecimal.valueOf(m)),b.multiply(BigDecimal.valueOf(n)));
    }

    // Sequential decomposition: quantity at prior blended unit value, then the remaining value/mix effect.
    static Attribution attribution(int ordersA,int ordersB,int unitsA,int unitsB,BigDecimal a,BigDecimal b) {
        var previous=new Volume(ordersA,unitsA,a,average(a,ordersA,4),average(a,unitsA,4));
        var current=new Volume(ordersB,unitsB,b,average(b,ordersB,4),average(b,unitsB,4));
        var volume=average(a.multiply(BigDecimal.valueOf(unitsB-unitsA)),unitsA,4);
        var change=b.subtract(a);
        return new Attribution(previous,current,yoy(BigDecimal.valueOf(ordersA),BigDecimal.valueOf(ordersB)),
            yoy(BigDecimal.valueOf(unitsA),BigDecimal.valueOf(unitsB)),averageChange(a,ordersA,b,ordersB),
            averageChange(a,unitsA,b,unitsB),volume,volume==null?null:change.subtract(volume),change);
    }

    private static final class Totals {
        int lines, previousCount, currentCount, both, declining, eligible, excludedZeroBase;
        int oldOrders, newOrders, oldUnits, newUnits;
        BigDecimal previous = ZERO, current = ZERO, commonPrevious = ZERO, commonCurrent = ZERO;
        final List<Ranked> top = new ArrayList<>();

        void add(int count, int before, int after, int unitsA, int unitsB, BigDecimal old, BigDecimal now) {
            lines += count;
            if (before > 0) previousCount++;
            if (after > 0) currentCount++;
            previous = previous.add(old);
            current = current.add(now);
            if (before > 0 && after > 0) {
                both++;
                if(old.compareTo(now)>0) declining++;
                oldOrders+=before;
                newOrders+=after;
                oldUnits+=unitsA;
                newUnits+=unitsB;
                commonPrevious = commonPrevious.add(old);
                commonCurrent = commonCurrent.add(now);
            }
        }

        Summary summary() {
            return new Summary(lines, previousCount, currentCount, both, previous, current, yoy(previous, current),
                commonPrevious, commonCurrent, yoy(commonPrevious, commonCurrent),
                previous.subtract(commonPrevious), current.subtract(commonCurrent),
                commonCurrent.subtract(commonPrevious), current.subtract(previous), declining);
        }
    }
}
