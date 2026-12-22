package io.channel;

import static io.channel.Model.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
    "spring.datasource.url=jdbc:h2:mem:remote;DB_CLOSE_DELAY=-1", "channel.scope=BIKE",
    "channel.intent-mode=openai", "channel.openai.model=local-example",
    "channel.openai.key=local-fixture", "channel.openai.timeout=3",
    "channel.openai.input-price=2", "channel.openai.output-price=5",
    "channel.dataagent.key=agent-fixture", "channel.dataagent.id=82", "channel.dataagent.timeout=3"
})
class IntegrationTest {
    static HttpServer fixture;
    static final AtomicReference<String> intentResponse = new AtomicReference<>();
    static final AtomicReference<String> graphResponse = new AtomicReference<>();
    static final AtomicReference<String> payload = new AtomicReference<>(), modelAuth = new AtomicReference<>(),
        graphAuth = new AtomicReference<>(), graphQuery = new AtomicReference<>();
    @Autowired Queries queries;
    @Autowired FollowUps crm;
    @Autowired ObjectMapper mapper;
    @Autowired DataAgent service;
    @Autowired Store store;
    @Autowired Access access;

    @DynamicPropertySource static void serve(DynamicPropertyRegistry registry) throws IOException {
        fixture = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        fixture.createContext("/v1/chat/completions", exchange -> {
            modelAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            payload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(exchange, "application/json", intentResponse.get());
        });
        fixture.createContext("/api/stream/search", exchange -> {
            graphAuth.set(exchange.getRequestHeaders().getFirst("X-API-Key"));
            graphQuery.set(exchange.getRequestURI().getQuery());
            reply(exchange, "text/event-stream", graphResponse.get());
        });
        fixture.start();
        String root="http://127.0.0.1:"+fixture.getAddress().getPort();
        registry.add("channel.openai.base-url", () -> root+"/v1/");
        registry.add("channel.dataagent.base-url", () -> root);
    }

    static void reply(HttpExchange x,String type,String body) throws IOException {
        byte[] data = Objects.toString(body,"error").getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type",type);
        x.sendResponseHeaders(body==null?503:200,data.length);
        try (var out=x.getResponseBody()) { out.write(data); }
    }

    @AfterAll static void close() { fixture.stop(0); }

    void slots(String content) throws IOException {
        intentResponse.set(mapper.writeValueAsString(Map.of("choices",List.of(Map.of("message",Map.of("content",content))),
                "usage",Map.of("prompt_tokens",120,"completion_tokens",40))));
    }

    Answer ask(String question) {
        return queries.ask(new Query(question,null,null,null,null,null,null,null,null));
    }

    @Test void compatibleEndpointActuallyChangesParametersAndMetersUsage() throws Exception {
        slots("{\"action\":\"QUERY\",\"channel\":\"BIKE\",\"limit\":2}");
        var a=ask("请列出两位需要关照的伙伴");
        assertThat(a.intent().provider()).isEqualTo("openai");
        assertThat(a.intent().estimatedCny()).isEqualByComparingTo("0.00044");
        assertThat(a.ranking()).hasSize(2);
        assertThat(a.ranking().get(0).resellerKey()).isEqualTo(531);
        assertThat(modelAuth.get()).isEqualTo("Bearer local-fixture");
        var request=mapper.readTree(payload.get());
        assertThat(request.at("/messages/1/content").asText()).isEqualTo(a.question());
        assertThat(request.path("stream").asBoolean()).isFalse();
        assertThat(request.path("model").asText()).isEqualTo("local-example");
        assertThat(payload.get()).doesNotContain("Sunny Place Bikes","8815.2889");
        assertThat(store.answer(a.queryId()).intent()).isEqualTo(a.intent());
    }

    @Test void forbiddenChannelMalformedAndUnavailableAreControlled() throws Exception {
        slots("{\"action\":\"QUERY\",\"channel\":\"VAR\"}");
        assertThatThrownBy(() -> ask("给我看另一组")).isInstanceOf(Problem.class);
        slots("{\"action\":\"QUERY\",\"sql\":\"unexpected\",\"limit\":3}");
        var fallback=ask("按减少金额排前五");
        assertThat(fallback.intent().provider()).isEqualTo("fallback");
        assertThat(fallback.intent().warning()).isNotEmpty();
        assertThat(fallback.ranking()).hasSize(5);
        intentResponse.set(null);
        assertThat(ask("只看专业自行车店").intent().provider()).isEqualTo("fallback");
        assertThat(store.tasks()).isEmpty();
    }

    @Test void dataAgentSseComparesCompleteRankingAndDoesNotTrustIntermediateText() throws Exception {
        var a=ask("");
        String rows=mapper.writeValueAsString(Map.of("ranking",a.ranking()));
        String events="data:{\"eventType\":\"NODE_OUTPUT\",\"text\":\"untrusted intermediate\"}\n\n"+
                "event:final_answer\ndata:"+mapper.writeValueAsString(Map.of("eventType","FINAL_ANSWER","text",rows))+"\n\n";
        graphResponse.set(events);
        assertThat(service.verify(a.queryId()).status()).isEqualTo("MATCH");
        assertThat(graphAuth.get()).isEqualTo("agent-fixture");
        assertThat(graphQuery.get()).contains("agentId=82","channel='BIKE'","channel_sales","nl2sqlOnly=false");
        assertThat(graphQuery.get()).doesNotContain("Sunny Place Bikes","8815.2889","agent-fixture");
        graphResponse.set(events.replace("3869.1491","3869.1492"));
        assertThat(service.verify(a.queryId()).status()).isEqualTo("MISMATCH");
        assertThatThrownBy(() -> crm.prepare(new NewDraft(a.queryId(),531))).isInstanceOf(Problem.class);
        var newQuery = ask("");
        graphResponse.set(events.replace("\"resellerKey\\\":531","\"resellerKey\\\":438"));
        assertThat(service.verify(newQuery.queryId()).status()).isEqualTo("MISMATCH");
        assertThat(store.tasks()).isEmpty();
    }

    @Test void independentPlanChecksAndScopeGate() throws Exception {
        slots("{\"action\":\"QUERY\"}");
        var a=ask("只看专业自行车店降额前三");
        var plan=DataAgent.Interpretation.from(a.plan());
        var json=mapper.writeValueAsString(Map.of("plan",plan,"ranking",a.ranking()));
        var events="data:"+mapper.writeValueAsString(Map.of("eventType","FINAL_ANSWER","text",json))+"\n\n";
        graphResponse.set(events);
        var verified=service.verify(a.queryId(),"SEMANTIC");
        assertThat(verified.status()).isEqualTo("MATCH");
        assertThat(verified.compared()).contains("metric","basis","limit");
        assertThat(graphQuery.get()).contains(a.question()).doesNotContain(a.ranking().get(0).name(),"8815.2889");
        graphResponse.set(events.replace("DECLINE","DECLINE_RATE"));
        assertThat(service.verify(a.queryId(),"SEMANTIC").status()).isEqualTo("MISMATCH");
        var b=ask("专业自行车店降额前三");
        graphResponse.set("data:"+mapper.writeValueAsString(Map.of("eventType","FINAL_ANSWER","text",
                mapper.writeValueAsString(Map.of("ranking",b.ranking()))))+"\n\n");
        assertThat(service.verify(b.queryId(),"SEMANTIC").status()).isEqualTo("UNVERIFIED");
        graphQuery.set(null);
        for (var text:List.of("销售额增幅前三","降额环比前三","降额前三，基期至少1000")) {
            var candidate=ask(text);
            assertThatThrownBy(()->service.verify(candidate.queryId())).isInstanceOf(Problem.class);
        }
        try {
            access.enter(new Actor("test","manager",Role.MANAGER,Channel.BIKE,true));
            assertThatThrownBy(()->service.verify(a.queryId())).isInstanceOf(Problem.class)
                    .hasMessageContaining("未绑定");
        } finally { access.leave(); }
        assertThat(graphQuery.get()).isNull();
    }

    @Test void missingFinalEventAndOutageFailClosed() {
        graphResponse.set("data:{\"eventType\":\"NODE_OUTPUT\",\"text\":\"{\\\"ranking\\\":[]}\"}\n\n");
        assertThat(service.verify(ask("").queryId()).status()).isEqualTo("UNVERIFIED");
        graphResponse.set(null);
        assertThat(service.verify(ask("").queryId()).status()).isEqualTo("UNVERIFIED");
    }
}
