package io.channel;

import static io.channel.Model.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Locale;

/** Only this server-side catalog can contribute SQL syntax. Values are bound separately. */
enum Metric {
    DECLINE("销售降额", "SALES", "DOWN", "old_amount - new_amount"),
    GROWTH("销售增额", "SALES", "UP", "new_amount - old_amount"),
    DECLINE_RATE("销售降幅", "RATE", "DOWN", "CAST(old_amount - new_amount AS DECIMAL(38,18)) / NULLIF(old_amount,0) * 100"),
    GROWTH_RATE("销售增幅", "RATE", "UP", "CAST(new_amount - old_amount AS DECIMAL(38,18)) / NULLIF(old_amount,0) * 100"),
    ORDER_DECLINE("订单减少笔数", "ORDERS", "DOWN", "old_orders - new_orders"),
    ORDER_GROWTH("订单增加笔数", "ORDERS", "UP", "new_orders - old_orders");

    final String label, measure, direction, expression;
    Metric(String label, String measure, String direction, String expression) {
        this.label=label;
        this.measure=measure;
        this.direction=direction;
        this.expression=expression;
    }

    static Metric parse(String code) {
        try { return valueOf(code.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException ex) { throw Problem.bad("不支持该排序口径，请从指标目录中选择。"); }
    }

    String unit(String currency) { return rate() ? "%" : orders() ? "笔" : currency; }
    boolean rate() { return measure.equals("RATE"); }
    boolean orders() { return measure.equals("ORDERS"); }
    boolean up() { return direction.equals("UP"); }

    Plan compile(Filters f, Basis basis, BigDecimal minBase) {
        if (f.year()<2012 || f.year()>2013 || f.quarter()<1 || f.quarter()>4 || f.year()==2013 && f.quarter()==4)
            throw Problem.bad("请选择 2012 Q1 至 2013 Q3 的完整季度。");
        if (minBase.signum()<0 || minBase.compareTo(new BigDecimal("1000000000000"))>0 || minBase.scale()>4)
            throw Problem.bad("上期销售额门槛须为非负金额，最多四位小数。");
        var now=LocalDate.of(f.year(), f.firstMonth(), 1);
        var prior=now.minusMonths(basis==Basis.YOY ? 12 : 3);
        return new Plan(this,label,measure,direction,unit(f.currency()),rate()?"上期销售额 > 0":"无",
            "BOTH","score DESC, dealer ASC",basis,prior,prior.plusMonths(3).minusDays(1),
            now,now.plusMonths(3).minusDays(1),minBase.setScale(4),f);
    }

    String sql(String template) {
        return template.replace("/*metric*/",expression);
    }

    BigDecimal score(BigDecimal old, BigDecimal now, int before, int after) {
        if (orders()) return BigDecimal.valueOf(up()? after-before : before-after);
        BigDecimal delta = up()? now.subtract(old) : old.subtract(now);
        if (!rate()) return delta;
        return old.signum()==0 ? null : delta.movePointRight(2).divide(old,8,RoundingMode.HALF_UP);
    }
}
