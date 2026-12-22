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
        assertThat(query(Map.of("question","按降幅排名")).get("status").asText()).isEqualTo("CLARIFY");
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
