package io.channel;

import static io.channel.Model.*;

import com.fasterxml.jackson.databind.*;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Optional independent NL2SQL check. Never executes or displays SQL returned by a model. */
@Service
class DataAgent {
    private final String endpoint, agentId, apiKey;
    private final int timeout;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Store store;
    private final Analytics analytics;
    private final TransactionTemplate tx;

    DataAgent(@Value("${channel.dataagent.base-url}") String base,
              @Value("${channel.dataagent.id}") String agentId,
              @Value("${channel.dataagent.key}") String apiKey,
              @Value("${channel.dataagent.timeout}") int timeout,
              ObjectMapper mapper, Clock clock, Store store, Analytics analytics, TransactionTemplate tx) {
        this.agentId = agentId;
        this.apiKey = apiKey;
        this.timeout = timeout;
        this.mapper = mapper;
        this.clock = clock;
        this.store = store;
        this.analytics = analytics;
        this.tx = tx;
        this.endpoint = base.isBlank() ? "" : Remote.endpoint(base, "/api/stream/search");
        if (enabled() && (!agentId.matches("[0-9]+") || apiKey.isBlank())) {
            throw new IllegalArgumentException("Set DATAAGENT_ID and DATAAGENT_API_KEY with DATAAGENT_URL");
        }
    }

    boolean enabled() { return !endpoint.isEmpty(); }

    CrossCheck verify(String id) {
        if (!enabled()) throw Problem.bad("尚未配置独立 DataAgent 服务。");
        var a = store.answer(id);
        if (a.summary() == null || a.ranking().isEmpty()) throw Problem.bad("需要有降额客户的榜单才能比对。");
        analytics.recheck(a);
        long start = System.nanoTime();
        CrossCheck check;
        try {
            String query = """
                只读查询 channel_sales，按 dealer 汇总 %d 年第 %d 季度与上年同期的 amount。
                order_day 是 yyyyMMdd 整数，currency='%s'，%s。
                仅保留两期都有订单且本期金额下降的经销商，按上期减本期的差额降序、dealer 升序取前 %d 家。
                只输出 JSON 对象 {"ranking":[{"resellerKey":整数,"previous":上期金额,"current":本期金额}]}，
                金额保留四位小数，不要千分位或其他解释。
                """.formatted(a.filters().year(), a.filters().quarter(), a.filters().currency(),
                    a.filters().channel() == Channel.ALL ? "全部授权渠道" : "channel='" + a.filters().channel() + "'",
                    a.filters().limit());
            URI uri = URI.create(endpoint + "?agentId=" + agentId + "&conversationId=" + Store.id()
                    + "&humanFeedback=false&nl2sqlOnly=false&query=" + URLEncoder.encode(query, StandardCharsets.UTF_8));
            var request = HttpRequest.newBuilder(uri).header("X-API-Key", apiKey)
                    .header("Accept", "text/event-stream").timeout(Duration.ofSeconds(timeout)).GET().build();
            var ranking = extract(Remote.body(request));
            boolean matched = matches(a.ranking(), ranking);
            check = new CrossCheck(id, matched ? "MATCH" : "MISMATCH",
                    matched ? "客户顺序、两期金额已逐行一致。" : "外部结果与本机 SQL 不一致，本次查询暂停回访。",
                    Remote.elapsed(start), clock.instant());
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            check = new CrossCheck(id, "UNVERIFIED", "外部服务或响应格式异常，本次查询暂停回访，请检查后重新查询。",
                    Remote.elapsed(start), clock.instant());
        }
        var result = check;
        tx.executeWithoutResult(status -> {
            store.ensureTrusted(id);
            store.record(result);
        });
        return result;
    }

    private JsonNode extract(String response) throws Exception {
        String answer = null;
        for (String line : response.lines().toList()) {
            if (!line.startsWith("data:")) continue;
            var event = mapper.readTree(line.substring(5).strip());
            if (event.path("error").asBoolean()) throw new IllegalArgumentException();
            if ("FINAL_ANSWER".equals(event.path("eventType").asText())) answer = event.path("text").asText();
        }
        if (answer == null) throw new IllegalArgumentException();
        answer = answer.strip().replaceFirst("^```(?:json)?\\s*", "").replaceFirst("\\s*```$", "");
        JsonNode list = mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,
            DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(answer).path("ranking");
        if (!list.isArray()) throw new IllegalArgumentException();
        return list;
    }

    private boolean matches(List<Ranked> expected, JsonNode rows) {
        if (rows.size() != expected.size()) return false;
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            var ref = expected.get(i);
            if (!row.path("resellerKey").asText().equals(String.valueOf(ref.resellerKey()))
                || new BigDecimal(row.path("previous").asText()).compareTo(ref.previous()) != 0
                || new BigDecimal(row.path("current").asText()).compareTo(ref.current()) != 0) return false;
        }
        return true;
    }
}
