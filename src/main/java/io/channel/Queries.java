package io.channel;

import static io.channel.Model.*;
import static io.channel.IntentClient.Action.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
class Queries {
    private final Analytics analytics;
    private final Store store;
    private final IntentClient client;
    private final Planner planner;
    private final Clock clock;

    Queries(Analytics analytics, Store store, IntentClient client, Planner planner, Clock clock) {
        this.analytics=analytics;
        this.store=store;
        this.client=client;
        this.planner=planner;
        this.clock=clock;
    }

    Answer ask(Query q) {
        long started=System.nanoTime();
        var parent=q.previousId()==null?null:store.answer(q.previousId());
        var parsed=client.extract(planner.text(q));
        var a=execute(q,parent,parsed,Store.id(),started);
        store.save(a);
        return a;
    }

    Replay replay(String id) {
        long start=System.nanoTime();
        var a=store.answer(id);
        var trace=a.trace();
        if(trace==null) throw Problem.conflict("旧快照缺少计划依据，请重新查询。");
        var parent=a.previousId()==null?null:store.answer(a.previousId());
        var b=execute(trace.input(),parent,new IntentClient.Parsed(trace.proposal(),a.intent()),id,start);
        return new Replay(id,Objects.equals(a.plan(),b.plan()),Objects.equals(a.focus(),b.focus())
            && Objects.equals(a.focusKey(),b.focusKey()),a.status().equals(b.status())
            && a.answer().equals(b.answer()) && Objects.equals(a.summary(),b.summary())
            && a.ranking().equals(b.ranking()) && a.monthly().equals(b.monthly())
            && Objects.equals(a.attribution(),b.attribution()) && a.eligibleCount()==b.eligibleCount()
            && a.excludedZeroBase()==b.excludedZeroBase(),SalesView.TSV_SHA256.equals(trace.dataset()),Remote.elapsed(start));
    }

    private Answer execute(Query q,Answer parent,IntentClient.Parsed parsed,String id,long start) {
        var steps=new ArrayList<Step>();
        steps.add(new Step("intent",parsed.trace().elapsedMs(),parsed.trace().provider()));
        long tick=System.nanoTime();
        var d=planner.decide(q,parent,parsed.slots());
        var plan=d.plan();
        var f=plan.filters();
        var reasons=new ArrayList<>(d.reasons());
        String title=planner.text(q);
        if(title.isBlank()) title=d.dealer()!=null?"查看经销商 #"+d.dealer():
                d.rank()!=null?"查看第 "+d.rank()+" 名":f.channel().label+" · "+plan.label()+"前 "+f.limit()+" 名";
        steps.add(new Step("plan",Remote.elapsed(tick),Planner.period(plan)+" · "+f.channel().label+" · "+plan.label()));
        var status=d.action().name();
        String message=d.clarification();
        var report=new Report(null,List.of(),List.of(),null,0,0);
        var selection=new Focus(id,null,null,"NONE",title);
        if (d.action()!=CLARIFY) {
            tick=System.nanoTime();
            report=analytics.run(plan);
            steps.add(new Step("aggregate",Remote.elapsed(tick),"季度、月份与指标核对 · "+report.summary().lines()+" 行"));
            boolean focused=d.action()==EXPLAIN || d.action()==DRAFT;
            boolean same=parent!=null && plan.equals(parent.plan()) && parent.summary()!=null;
            if (report.summary().lines()==0) {
                status="EMPTY";
                message="该范围两期都没有订单，请更换渠道、季度或币种。";
            } else if (focused) {
                if(same && !Analytics.matches(parent,report)) throw Problem.mismatch();
                var rank=d.rank();
                var key=d.dealer()!=null?d.dealer():rank==null && same?parent.focusKey():null;
                var row=report.ranking().stream().filter(r->(key==null || key==r.resellerKey())
                    && (rank==null || rank==r.rank()) && (key!=null || rank!=null)).findFirst();
                if(row.isEmpty()) {
                    status="CLARIFY";
                    message="当前排名中没有唯一匹配项。请核对客户编号、名次和筛选范围。";
                    reasons.add(message);
                    report=new Report(null,List.of(),List.of(),null,0,0);
                } else {
                    var r=row.get();
                    String source=d.dealer()!=null?"CUSTOMER_ID":rank!=null?"RANK":"PARENT_FOCUS";
                    var original=same && parent.focus()!=null ? parent.focus():selection;
                    selection=new Focus(original.listId(),r.resellerKey(),r.rank(),source,original.originalQuestion());
                    reasons.add(source+" → 第 "+r.rank()+" 名 #"+r.resellerKey());
                    message=explain(r,plan,d.action()==DRAFT);
                }
            } else message=describe(report,plan,d.breakdown());
        }
        if(selection.resellerKey()!=null) {
            var initial=answer(q,id,title,status,plan,report,message,selection,parsed,reasons,steps,start);
            tick=System.nanoTime();
            var evidence=analytics.evidence(initial,selection.resellerKey());
            steps.add(new Step("evidence",Remote.elapsed(tick),"明细与金额、订单、件数一致 · "+evidence.lines().size()+" 行"));
        }
        return answer(q,id,title,status,plan,report,message,selection,parsed,reasons,steps,start);
    }

    private Answer answer(Query q,String id,String title,String status,Plan p,Report r,String message,
                          Focus focus,IntentClient.Parsed parsed,List<String> reasons,List<Step> steps,long start) {
        var trace=new Trace(q,parsed.slots(),List.copyOf(reasons),List.copyOf(steps),SalesView.TSV_SHA256);
        return new Answer(status,id,q.previousId(),title,message,p.filters(),r.summary(),r.ranking(),r.monthly(),
                Remote.elapsed(start),clock.instant(),focus.resellerKey(),parsed.trace(),p,focus,trace,r.attribution(),
                r.eligibleCount(),r.excludedZeroBase());
    }

    private String describe(Report report,Plan plan,boolean breakdown) {
        var s=report.summary();
        var v=report.attribution();
        var f=plan.filters();
        String compare=plan.basis()==Basis.YOY?"同比":"环比";
        String text=f.channel().label+"销售额"+percentage(s.yoy(),compare)+"。两期均下单的 "+s.commonCount()+
            " 家经销商销售额"+percentage(s.commonYoy(),compare)+"，其中 "+s.declining()+" 家销售额下降。";
        if(breakdown) {
            return text+"仅本期交易 "+money(s.currentOnly())+"，仅上期交易 "+money(s.priorOnly())+
                "，共同客户变动 "+money(s.commonChange())+"，合计净变化 "+money(s.change())+" "+f.currency()+
                "。共同客户订单 "+v.previous().orders()+" → "+v.current().orders()+" 笔，件数 "+
                v.previous().units()+" → "+v.current().units()+"，每件平均金额 "+money(v.previous().perUnit())+" → "+
                money(v.current().perUnit())+"。产品组合或折扣的作用还需核实。";
        }
        if(report.ranking().isEmpty()) return text+"在当前门槛下，符合「"+plan.label()+"」条件的客户为 0 家。";
        var lead=report.ranking().get(0);
        return text+"按"+plan.label()+"重排，共 "+report.eligibleCount()+" 家符合，首位为 "+lead.name()+
            "（#"+lead.resellerKey()+"），"+score(plan,lead.score())+"。";
    }

    private String explain(Ranked r,Plan plan,boolean draft) {
        var v=Analytics.attribution(r.previousOrders(),r.currentOrders(),r.previousUnits(),r.currentUnits(),
                r.previous(),r.current());
        return r.name()+"（#"+r.resellerKey()+"）两期均有购买，订单数 "+r.previousOrders()+" → "+
            r.currentOrders()+" 笔，商品件数 "+r.previousUnits()+" → "+r.currentUnits()+"，销售额 "+
            money(r.previous())+" → "+money(r.current())+" "+plan.filters().currency()+"，"+plan.label()+" "+
            score(plan,r.score())+"。每件平均金额 "+money(v.previous().perUnit())+" → "+
            money(v.current().perUnit())+"。仅凭交易不能证明客户流失。建议回访核实产品组合和补货计划。"+
            (draft?" 请核对经销商、负责人和日期，确认前不会写入模拟 CRM。":"");
    }

    private String score(Plan p,BigDecimal value) {
        return String.format(Locale.US,p.metric().rate()?"%,.4f":p.metric().orders()?"%,.0f":"%,.2f",value)+" "+p.unit();
    }

    private String percentage(BigDecimal n,String basis) {
        if(n==null) return "上期基数为零，无法计算"+basis;
        return n.signum()==0?"与上期持平":basis+(n.signum()>0?"增长 ":"下降 ")+n.abs()+"%";
    }
    private String money(BigDecimal n) { return n==null?"暂无":String.format(Locale.US,"%,.2f",n); }
}
