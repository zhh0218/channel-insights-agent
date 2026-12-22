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

    private Map<String, Object> params(Filters f) {
        access.check(f);
        var start = LocalDate.of(f.year(), f.firstMonth(), 1);
        var end = start.plusMonths(3).minusDays(1);
        List<Channel> channels = f.channel() == Channel.ALL ? access.allowed() : List.of(f.channel());
        var p = new HashMap<String, Object>();
        p.put("start", dayKey(start));
        p.put("finish", dayKey(end));
        p.put("prior", dayKey(start.minusYears(1)));
        p.put("priorEnd", dayKey(end.minusYears(1)));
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
        var args = params(f);
        var totals = new Totals();
        db.query(dealersSql, args, rs -> {
            var old = rs.getBigDecimal("old_amount");
            var now = rs.getBigDecimal("new_amount");
            int oldOrders = rs.getInt("old_orders"), newOrders = rs.getInt("new_orders");
            totals.add(rs.getInt("lines"), oldOrders, newOrders, old, now);
            if (oldOrders > 0 && newOrders > 0 && old.compareTo(now) > 0) {
                totals.declining++;
                if (totals.declining <= f.limit()) {
                    totals.top.add(new Ranked(totals.declining, rs.getInt("dealer"), rs.getString("dealer_name"),
                        Channel.valueOf(rs.getString("channel")), old, now, old.subtract(now), yoy(old, now),
                        oldOrders, newOrders));
                }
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
        return new Report(summary, List.copyOf(totals.top), monthly);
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
        var live = run(a.filters());
        if (!live.summary().equals(a.summary()) || !live.ranking().equals(a.ranking())
            || !live.monthly().equals(a.monthly())) throw Problem.mismatch();
    }

    Evidence evidence(Answer a, int key) {
        var args = params(a.filters());
        var row = a.ranking().stream().filter(r -> r.resellerKey() == key).findFirst().orElseThrow(Problem::missing);
        args.put("dealer", key);
        var lines = db.query(evidenceSql, args, (rs, n) -> new Line(
            LocalDate.parse(rs.getString(1), DateTimeFormatter.BASIC_ISO_DATE), rs.getString(2),
            rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getBigDecimal(6)));
        checkPeriod(lines, a.filters().year() - 1, row.previous(), row.previousOrders());
        checkPeriod(lines, a.filters().year(), row.current(), row.currentOrders());
        if (!row.decline().equals(row.previous().subtract(row.current()))) throw Problem.mismatch();
        return new Evidence(a.queryId(), row, a.filters(), lines, "AdventureWorksDW · FactResellerSales",
                SalesView.TSV_SHA256, true);
    }

    private void checkPeriod(List<Line> lines, int year, BigDecimal amount, int orders) {
        var period = lines.stream().filter(l -> l.date().getYear() == year).toList();
        if (period.isEmpty() || period.stream().map(Line::amount).reduce(ZERO, BigDecimal::add).compareTo(amount) != 0
            || period.stream().map(Line::orderId).distinct().count() != orders) throw Problem.mismatch();
    }

    private static final class Totals {
        int lines, previousCount, currentCount, both, declining;
        BigDecimal previous = ZERO, current = ZERO, commonPrevious = ZERO, commonCurrent = ZERO;
        final List<Ranked> top = new ArrayList<>();

        void add(int count, int before, int after, BigDecimal old, BigDecimal now) {
            lines += count;
            if (before > 0) previousCount++;
            if (after > 0) currentCount++;
            previous = previous.add(old);
            current = current.add(now);
            if (before > 0 && after > 0) {
                both++;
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
