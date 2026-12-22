package io.channel;

import static io.channel.Model.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
    "spring.datasource.url=jdbc:h2:mem:rowcheck", "channel.intent-mode=offline", "channel.scope=BIKE",
    "channel.dataagent.id=1", "channel.dataagent.key=fixture", "DATAAGENT_RESULT_SET=true"
})
class DataAgentRowsTest {
    static HttpServer upstream;
    static AtomicReference<String> response = new AtomicReference<>(), request = new AtomicReference<>();
    @Autowired DataAgent service;
    @Autowired ObjectMapper mapper;
    @Autowired Queries queries;
    @Autowired FollowUps followUps;

    @DynamicPropertySource static void server(DynamicPropertyRegistry registry) throws Exception {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/api/stream/search", x -> {
            request.set(x.getRequestURI().getQuery());
            byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("Content-Type", "text/event-stream");
            x.sendResponseHeaders(200, bytes.length);
            try (var out = x.getResponseBody()) { out.write(bytes); }
        });
        upstream.start();
        registry.add("channel.dataagent.base-url", () -> "http://127.0.0.1:" + upstream.getAddress().getPort());
    }

    @AfterAll static void close() { upstream.stop(0); }

    String event(String type, String text, boolean done) throws Exception {
        return "data:" + mapper.writeValueAsString(Map.of(
                "threadId", "upstream-01", "agentId", "1", "eventType", "NODE_OUTPUT",
                "nodeName", done ? "" : "SqlExecuteNode", "textType", type,
                "text", text, "error", false, "complete", done)) + "\n\n";
    }

    String row(String dealer, String oldAmount, String newAmount) throws Exception {
        var rows = List.of(Map.of("dealer", dealer, "previous_amount", oldAmount, "current_amount", newAmount));
        var table = Map.of("column", List.of("dealer","previous_amount","current_amount"), "data", rows);
        return event("RESULT_SET", mapper.writeValueAsString(Map.of("resultSet", table)), false);
    }

    @Test void doNotPromotePartialOrAmbiguousTables() throws Exception {
        var result = row("531", "12684.4380", "3869.1491");
        var end = event("TEXT", "", true);
        for (String invalid : List.of(result, end, result + result + end, result + end + end,
                result.replace("SqlExecuteNode","PlannerNode") + end,
                result + end.replace("upstream-01", "upstream-02"),
                result.replace("previous_amount", "unknown") + end,
                result.replace("12684.4380", "1.23456") + end,
                result + end.replace("\"error\":false","\"error\":true"))) {
            assertThatThrownBy(() -> DataAgentRows.read(mapper, invalid, "1")).isInstanceOf(Exception.class);
        }
    }

    @Test void missingQuarterIsNotZeroSales() throws Exception {
        var a = queries.ask(new Query("只看专业自行车店", null, null, null, null, null, 1, null, null));
        var end = event("TEXT", "", true);
        var good = row("531","12684.4380","3869.1491");
        response.set(event("SQL", "ignored", false) + good + end);
        var result = service.verify(a.queryId());
        assertThat(result.status()).isEqualTo("MATCH");
        assertThat(result.upstreamThread()).isEqualTo("upstream-01");
        assertThat(request.get()).contains("nl2sqlOnly=true", "20120701", "20130930", "NULL");
        assertThat(request.get().split("&query=",2)[1])
                .doesNotContain("531", "12684", "3869");
        // Actual false leader when ELSE 0 replaced the missing quarter in a local 4B run.
        response.set(row("135","10335.4680","0.0000") + end);
        assertThat(service.verify(a.queryId()).status()).isEqualTo("MISMATCH");
        assertThatThrownBy(() -> followUps.prepare(new NewDraft(a.queryId(),531))).isInstanceOf(Problem.class);
        var b = queries.ask(new Query("只看专业自行车店", null, null, null, null, null, 1, null, null));
        response.set(good);
        assertThat(service.verify(b.queryId()).status()).isEqualTo("UNVERIFIED");
        assertThatThrownBy(() -> followUps.prepare(new NewDraft(b.queryId(),531))).isInstanceOf(Problem.class);
    }
}
