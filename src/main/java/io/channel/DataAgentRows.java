package io.channel;

import static io.channel.Model.*;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Read the completed upstream SQL result, never SQL code or model prose. */
final class DataAgentRows {
    private DataAgentRows() {}

    static String question(Plan plan) {
        var day = DateTimeFormatter.BASIC_ISO_DATE;
        var f = plan.filters();
        String channel = f.channel() == Channel.ALL ? "" : " 且 channel='" + f.channel() + "'";
        return ("查询 channel_sales 表，先筛选 currency='%s'%s 的行，按 dealer 分组。"
                + "分别求 order_day 在 %s 到 %s 之间的 amount 之和（命名为 previous_amount）"
                + "与 order_day 在 %s 到 %s 之间的 amount 之和（命名为 current_amount）。"
                + "未落入对应日期区间的行取 NULL 而非 0，确保两期均有记录。"
                + "只保留两个合计都非 NULL 且 previous_amount 大于 current_amount 的客户，"
                + "按 previous_amount 与 current_amount 的差值降序、dealer 升序取前 %d 行。")
                .formatted(f.currency(), channel, day.format(plan.priorStart()), day.format(plan.priorEnd()),
                        day.format(plan.start()), day.format(plan.end()), f.limit());
    }

    record Result(JsonNode payload, String threadId) {}

    static Result read(ObjectMapper mapper, String response, String agent) throws Exception {
        var reader = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        String thread = null;
        JsonNode table = null;
        boolean completed = false;
        for (String line : response.lines().toList()) {
            if (!line.startsWith("data:")) continue;
            JsonNode event = reader.readTree(line.substring(5).strip());
            String id = event.path("threadId").asText("");
            if (completed || !agent.equals(event.path("agentId").asText()) ||
                    !id.matches("[a-zA-Z0-9_-]{1,80}") || (thread != null && !id.equals(thread)) ||
                    !event.path("error").isBoolean() || event.path("error").asBoolean() ||
                    !event.path("complete").isBoolean() || !"NODE_OUTPUT".equals(event.path("eventType").asText()))
                throw new IllegalArgumentException("Invalid DataAgent event");
            thread = id;
            completed = event.path("complete").asBoolean();
            if ("RESULT_SET".equals(event.path("textType").asText())) {
                if (completed || table != null || !"SqlExecuteNode".equals(event.path("nodeName").asText()))
                    throw new IllegalArgumentException("Ambiguous SQL result");
                JsonNode body = reader.readTree(event.path("text").asText());
                table = body.path("resultSet");
            }
        }
        var columns = List.of("dealer", "previous_amount", "current_amount");
        if (!completed || table == null || table.hasNonNull("errorMsg")
                || !table.path("column").equals(mapper.valueToTree(columns)) || !table.path("data").isArray())
            throw new IllegalArgumentException("No complete SQL result");
        var payload = mapper.createObjectNode();
        var ranking = payload.putArray("ranking");
        for (var row : table.path("data")) {
            if (row.size() != columns.size() || !row.path("dealer").asText().matches("[1-9][0-9]{0,9}") ||
                    !row.path("previous_amount").asText().matches("-?[0-9]{1,16}(\\.[0-9]{1,4})?") ||
                    !row.path("current_amount").asText().matches("-?[0-9]{1,16}(\\.[0-9]{1,4})?"))
                throw new IllegalArgumentException("Unexpected row shape");
            ranking.addObject().put("resellerKey", row.get("dealer").asText())
                    .put("previous", row.get("previous_amount").asText())
                    .put("current", row.get("current_amount").asText());
        }
        return new Result(payload, thread);
    }
}
