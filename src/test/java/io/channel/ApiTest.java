package io.channel;

import static io.channel.Model.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:api;DB_CLOSE_DELAY=-1", "channel.scope=ALL",
    "channel.intent-mode=offline", "channel.dataagent.base-url="
})
@AutoConfigureMockMvc
class ApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;
    @Autowired Store store;
    @Autowired FollowUps crm;

    JsonNode call(MockHttpServletRequestBuilder request, Object data, int status) throws Exception {
        if (data != null) request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(data));
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return mapper.readTree(response.getContentAsByteArray());
    }

    JsonNode query(Object data) throws Exception { return call(post("/api/query"), data, 200); }

    @Test void unsupportedMeasuresMustNotBecomeSalesRankings() throws Exception {
        var list=query(Map.of("question","两期客户销售增幅前五"));
        for(var t:List.of("按每单成本降幅排前三位","退货率增加最多的是谁","哪两家满意度降得最多",
                "履约率下降幅度最大的四家","销售费用同比增加的前两家","回款周期排名","列出投诉数量增长前四",
                "按订单笔数的增幅排前三","按订单数增长率排名","按单量跌幅列前三","件数减少榜",
                "按交货时长下降排名","华北区域增额前五","收款金额减少前三","增长和下降各五家",
                "给#167、#594安排回访","同时给两个编号 167 和 594 安排回访","先给第一个和第三个安排回访","切到增值经销商，就给这家回访")) {
            var result=query(Map.of("previousId",list.path("queryId").asText(),"question",t));
            assertThat(result.get("status").asText()).as(t).isEqualTo("CLARIFY");
            assertThat(result.path("ranking").size()).isZero();
            assertThat(result.path("focusKey").isNull()).isTrue();
            assertThat(result.get("plan")).isEqualTo(list.get("plan"));
        }
    }

    @Test void scoreAndUnitsChangeIndependentlyOfSalesTotals() throws Exception {
        var sales=query(Map.of("question","同比销售降额前五"));
        String id=sales.get("queryId").asText();
        var rate=query(Map.of("previousId",id,"question","换成相对降幅，前五个"));
        var growth=query(Map.of("previousId",id,"metric","GROWTH"));
        var orders=query(Map.of("previousId",id,"question","订单笔数变少的前五位"));
        assertThat(rate.at("/ranking/0/resellerKey").asInt()).isEqualTo(396);
        assertThat(rate.at("/plan/unit").asText()).isEqualTo("%");
        assertThat(growth.at("/ranking/0/resellerKey").asInt()).isEqualTo(491);
        assertThat(growth.at("/ranking/0/score").asDouble()).isPositive();
        assertThat(orders.at("/plan/metric").asText()).isEqualTo("ORDER_DECLINE");
        assertThat(orders.get("eligibleCount").intValue()).isZero();
        assertThat(orders.get("ranking").size()).isZero();
        assertThat(orders.get("summary")).isEqualTo(sales.get("summary"));
        var v=orders.get("attribution");
        assertThat(v.at("/previous/orders").asInt()).isEqualTo(171);
        assertThat(v.at("/current/orders").asInt()).isEqualTo(171);
        assertThat(v.at("/previous/units").asInt()).isEqualTo(8309);
        assertThat(v.at("/current/units").asInt()).isEqualTo(9466);
        assertThat(v.at("/perUnitPct").asDouble()).isEqualTo(-18.08);
        assertThat(v.at("/unitsPct").asDouble()).isEqualTo(13.92);
        var restricted=query(Map.of("previousId",rate.get("queryId").asText(),"question","上期金额至少1万"));
        assertThat(restricted.at("/plan/minBase").asDouble()).isEqualTo(10000);
        assertThat(restricted.at("/plan/metric").asText()).isEqualTo("DECLINE_RATE");
        for (var row:restricted.get("ranking")) assertThat(row.path("previous").asDouble()).isGreaterThanOrEqualTo(10000);
        assertThat(query(Map.of("question","不是降额，按增额排前三")).at("/plan/metric").asText()).isEqualTo("GROWTH");
        assertThat(query(Map.of("question","上期金额至少五千")).at("/plan/minBase").asInt()).isEqualTo(5000);
        assertThat(Metric.DECLINE_RATE.score(java.math.BigDecimal.ZERO,java.math.BigDecimal.ONE,0,1)).isNull();
    }

    @Test void previousQuarterRollsOverAndOriginalFocusIsNotReused() throws Exception {
        var a=query(Map.of("question","2013年第一季度环比销售降额前三"));
        assertThat(a.at("/plan/priorStart").asText()).isEqualTo("2012-10-01");
        assertThat(a.at("/plan/priorEnd").asText()).isEqualTo("2012-12-31");
        var b=query(Map.of("previousId",a.path("queryId").asText(),"question","上一季度"));
        var next=query(Map.of("previousId",b.path("queryId").asText(),"question","下一个季度环比"));
        assertThat(next.at("/plan/start").asText()).isEqualTo("2013-01-01");
        assertThat(b.at("/plan/start").asText()).isEqualTo("2012-10-01");
        assertThat(b.at("/plan/basis").asText()).isEqualTo("QOQ");
        assertThat(b.at("/plan/priorStart").asText()).isEqualTo("2012-07-01");
        call(post("/api/query"),Map.of("metric","GROWTH","sort","DECLINE"),400);
        call(post("/api/query"),Map.of("minBase",-1),400);
    }

    @Test void selectThenReferByPronounAndReplayWithoutWriting() throws Exception {
        var a=query(Map.of("channel","BIKE"));
        var id=a.get("queryId").asText();
        int second=a.at("/ranking/1/resellerKey").asInt(),first=a.at("/ranking/0/resellerKey").asInt();
        var b=query(Map.of("previousId",id,"rank",2));
        var focus=b.path("queryId").asText();
        var d=query(Map.of("previousId",focus,"question","给这家准备回访"));
        var target=d.get("queryId").asText();
        assertThat(d.path("focusKey").asInt()).isEqualTo(second);
        assertThat(d.at("/focus/listId").asText()).isEqualTo(id);
        assertThat(d.at("/focus/source").asText()).isEqualTo("PARENT_FOCUS");
        var changed=query(Map.of("previousId",focus,"metric","DECLINE_RATE"));
        assertThat(changed.path("focusKey").isNull()).isTrue();
        for(var parent:List.of(id,changed.get("queryId").asText())) {
            var ambiguous=query(Map.of("previousId",parent,"question","看下这家的订单"));
            assertThat(ambiguous.path("status").asText()).isEqualTo("CLARIFY");
        }
        assertThat(query(Map.of("previousId",id,"rank",2,"resellerKey",first)).get("status").asText()).isEqualTo("CLARIFY");
        call(get("/api/queries/"+target+"/evidence/"+first),null,409);
        call(post("/api/drafts"),Map.of("queryId",target,"resellerKey",first),409);
        var count=store.drafts().size();
        var replay=call(post("/api/queries/"+target+"/replay"),Map.of(),200);
        for(var k:List.of("planMatched","focusMatched","resultMatched","datasetMatched"))
            assertThat(replay.get(k).asBoolean()).isTrue();
        assertThat(store.drafts()).hasSize(count);
        var draft=call(post("/api/drafts"),Map.of("queryId",target,"resellerKey",second),200);
        assertThat(draft.at("/binding/rank").asInt()).isEqualTo(2);
        assertThat(draft.at("/binding/orders").size()).isPositive();
    }

    @Test void twoTurnsAndDrillDown() throws Exception {
        var a = query(Map.of("question","全渠道按减少金额排前五"));
        assertThat(a.at("/ranking/0/resellerKey").asInt()).isEqualTo(167);
        assertThat(a.at("/intent/estimatedCny").asDouble()).isZero();
        var b = query(Map.of("previousId",a.get("queryId").asText(),"question","只看专业自行车店"));
        assertThat(b.get("filters")).isEqualTo(((ObjectNode)a.get("filters")).put("channel","BIKE"));
        assertThat(b.at("/ranking/0/resellerKey").asInt()).isEqualTo(531);
        assertThat(b.at("/ranking/0/decline").asText()).isEqualTo("8815.2889");
        String id = b.get("queryId").asText();
        assertThat(call(get("/api/queries/"+id),null,200)).isEqualTo(b);
        var lines = call(get("/api/queries/"+id+"/evidence/531"),null,200);
        assertThat(lines.get("verified").asBoolean()).isTrue();
        assertThat(lines.get("lines").size()).isEqualTo(13);
        call(get("/api/queries/"+id+"/evidence/167"),null,404);
        var reason = query(Map.of("previousId",id,"question","第一名为什么不买了？"));
        assertThat(reason.get("focusKey").asInt()).isEqualTo(531);
        assertThat(reason.get("answer").asText()).contains("两期均有购买","不能证明客户流失","核实");
        var varChannel = query(Map.of("previousId",id,"question","只看增值经销商"));
        assertThat(varChannel.at("/summary/declining").asInt()).isEqualTo(37);
        assertThat(varChannel.at("/ranking/0/resellerKey").asInt()).isEqualTo(167);
        var warehouse = query(Map.of("previousId",id,"question","只看仓储经销商"));
        assertThat(warehouse.at("/ranking/0/resellerKey").asInt()).isEqualTo(166);
        var ambiguous = query(Map.of("previousId",id,"question","整体增长，老客户怎么样？"));
        assertThat(ambiguous.get("status").asText()).isEqualTo("CLARIFY");
        assertThat(ambiguous.get("summary").isNull()).isTrue();
        assertThat(query(Map.of("question","整体为什么增长")).get("answer").asText()).contains("730,212.52");
    }

    @Test void noOrdersAndZeroBaseAreNotZeroPercentGrowth() throws Exception {
        var no = query(Map.of("channel","VAR","year",2012,"quarter",1,"currency","EUR"));
        assertThat(no.get("status").asText()).isEqualTo("EMPTY");
        assertThat(no.get("ranking").size()).isZero();
        assertThat(no.get("monthly").size()).isEqualTo(3);
        var zero = query(Map.of("question","2013 年第 1 季度同比","previousId",no.get("queryId").asText()));
        assertThat(zero.at("/summary/current").asDouble()).isPositive();
        assertThat(zero.at("/summary/previous").asDouble()).isZero();
        assertThat(zero.at("/summary/yoy").isNull()).isTrue();
        assertThat(zero.get("answer").asText()).contains("无法计算同比");
    }

    @Test void unsupportedConditionsAndUnknownFields() throws Exception {
        for (var invalid : List.of(Map.of("scope","ALL"),Map.of("cohort","HISTORIC"),Map.of("sort","Y0Y"),
                Map.of("limit",101),Map.of("limit",0),Map.of("currency","RMB"),Map.of("year",2013,"quarter",4),
                Map.of("question","只看增值经销商","channel","BIKE"),Map.of("channel","OTHER"),Map.of("channel",0))) {
            call(post("/api/query"), invalid, 400);
        }
        call(post("/api/query"), Map.of("previousId","unknown"),404);
        assertThat(query(Map.of("question","只看便利店")).get("status").asText()).isEqualTo("CLARIFY");
        assertThat(query(Map.of("question","按降幅排名")).at("/plan/metric").asText()).isEqualTo("DECLINE_RATE");
        var q = query(Map.of("question","老客户怎么样？"));
        call(post("/api/drafts"),Map.of("queryId",q.get("queryId").asText(),"resellerKey",531),400);
    }

    @Test void noWriteForPreviewInvalidEditOrStaleVersionAndWithdrawnDraft() throws Exception {
        int before = store.tasks().size();
        var a = query(Map.of("question","给第一名安排回访"));
        assertThat(a.get("status").asText()).isEqualTo("DRAFT");
        var d = call(post("/api/drafts"),Map.of("queryId",a.get("queryId").asText(),"resellerKey",167),200);
        String path = "/api/drafts/"+d.get("id").asText();
        call(post(path+"/confirm"),Map.of("version",1,"confirmed",true),400);
        call(post(path+"/confirm"),Map.of("version",1,"confirmed","true"),400);
        call(put(path),Map.of("version",1,"owner","销售","note","库存？","dueDate",LocalDate.now().minusDays(1)),400);
        var updated = call(put(path),Map.of("version",1,"owner","李明","note","补货情况？","dueDate",LocalDate.now().plusDays(1)),200);
        assertThat(updated.get("version").asInt()).isEqualTo(2);
        call(post(path+"/confirm"),Map.of("version",2,"confirmed",false),400);
        call(post(path+"/confirm"),Map.of("version",1,"confirmed",true),409);
        call(put(path),Map.of("version",1),409);
        call(post(path+"/cancel"),Map.of("version",2),200);
        call(post(path+"/confirm"),Map.of("version",3,"confirmed",true),409);
        assertThat(store.tasks()).hasSize(before);
    }

    @Test void concurrentConfirmationCreatesExactlyOneTask() throws Exception {
        int before = store.tasks().size();
        var a = query(Map.of("channel","BIKE"));
        var d = crm.prepare(new NewDraft(a.get("queryId").asText(),531));
        var saved = crm.edit(d.id(),new Edit(1,"销售经理",LocalDate.now().plusDays(1),"如何调整补货？"));
        var pool = Executors.newFixedThreadPool(6);
        try {
            var work = Collections.<Callable<Task>>nCopies(12, () -> crm.confirm(d.id(),new Confirm(saved.version(),true)));
            var results = pool.invokeAll(work,20,TimeUnit.SECONDS);
            for (var result : results) assertThat(result.get()).isEqualTo(results.get(0).get());
            assertThat(store.tasks()).hasSize(before+1);
            assertThatThrownBy(() -> crm.edit(d.id(),new Edit(2,"",null,""))).isInstanceOf(Problem.class);
        } finally { pool.shutdownNow(); }
    }

    @Test void changedSnapshotStopsFollowUp() throws Exception {
        var a = query(Map.of("channel","BIKE"));
        String id = a.get("queryId").asText();
        var d = crm.prepare(new NewDraft(id,531));
        crm.edit(d.id(),new Edit(1,"销售组",LocalDate.now().plusDays(1),"库存？"));
        db.update("UPDATE answers SET payload=REPLACE(payload,'8815.2889','9999.9999') WHERE id=?",id);
        call(post("/api/drafts/"+d.id()+"/confirm"),Map.of("version",2,"confirmed",true),409);
        call(get("/api/queries/"+id+"/evidence/531"),null,409);
        assertThatThrownBy(() -> store.task(d.id())).isInstanceOf(Problem.class);
    }
}
