package io.channel;

import static org.junit.jupiter.api.Assertions.*;

import io.channel.Model.Answer;
import io.channel.Model.Channel;
import io.channel.Model.Query;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Opt in with -Dtest=LocalModelIT. Requires llama.cpp on the local machine. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
    "spring.datasource.url=jdbc:h2:mem:localModelIT;DB_CLOSE_DELAY=-1",
    "channel.intent-mode=openai", "channel.openai.key=",
    "channel.openai.base-url=http://127.0.0.1:${PILOT_MODEL_PORT:18183}/v1", "channel.openai.json-schema=true", "channel.openai.model=local-qwen",
    "channel.openai.timeout=120", "channel.scope=ALL", "channel.dataagent.base-url="
})
class LocalModelIT {
    @Autowired Queries queries;

    Answer ask(String question, String previousId) {
        var reply = queries.ask(new Query(question, previousId, null, null, null, null, null, null, null));
        var trace = reply.intent();
        System.out.printf("%s %s %s %s ms, %s + %s tokens%n", trace.provider(), trace.action(),
            reply.filters().channel(), trace.elapsedMs(), trace.inputTokens(), trace.outputTokens());
        assertEquals("openai", trace.provider(), "No rule fallback allowed in this test");
        assertTrue(trace.inputTokens() > 0 && trace.outputTokens() > 0);
        return reply;
    }

    @Test void localIntentAndEvidence() {
        var first = ask("全渠道按销售额减少金额排前五名", null);
        assertEquals("QUERY", first.intent().action());
        assertEquals(167, first.ranking().get(0).resellerKey());
        var bike = ask("只看专业自行车店", first.queryId());
        assertEquals("QUERY", bike.intent().action());
        assertEquals(Channel.BIKE, bike.filters().channel());
        assertEquals(531, bike.ranking().get(0).resellerKey());
        var reason = ask("第一名为什么不买了？", bike.queryId());
        assertEquals("EXPLAIN", reason.intent().action());
        assertEquals(531, reason.focusKey());
        assertTrue(reason.answer().contains("不能证明"));
        var alt = ask("换成增值经销商，取减少金额前3名", first.queryId());
        assertEquals("QUERY", alt.intent().action());
        assertEquals(3, alt.ranking().size());
        assertEquals(Channel.VAR, alt.filters().channel());
        assertEquals("DRAFT", ask("给首位客户安排回访", alt.queryId()).intent().action());
    }
}
