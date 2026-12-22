package io.channel;

import static io.channel.Model.*;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Explicit opt-in. This test sends a request to the operator's own DataAgent. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
    "spring.datasource.url=jdbc:h2:mem:agentIt", "channel.intent-mode=offline", "channel.scope=BIKE"
})
class DataAgentIT {
    @Autowired DataAgent dataAgent;
    @Autowired Queries queries;

    @Test void compareSpecialtyChannelFromRealService() {
        assertThat(dataAgent.enabled()).as("Configure DATAAGENT_URL, DATAAGENT_ID and DATAAGENT_API_KEY").isTrue();
        var answer=queries.ask(new Query("只看专业自行车店",null,null,null,null,null,null,null,null));
        String mode=System.getenv().getOrDefault("DATAAGENT_CHECK_MODE","RESULT");
        var verified=dataAgent.verify(answer.queryId(),mode);
        assertThat(verified.mode()).isEqualTo(mode);
        assertThat(verified.upstreamThread()).isNotBlank();
        assertThat(verified.status()).as(verified.message()).isEqualTo("MATCH");
    }
}
