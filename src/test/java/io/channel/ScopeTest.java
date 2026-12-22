package io.channel;

import static io.channel.Model.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
    "spring.datasource.url=jdbc:h2:mem:scope;DB_CLOSE_DELAY=-1",
    "channel.scope=BIKE", "channel.intent-mode=offline", "channel.dataagent.base-url="
})
class ScopeTest {
    @Autowired Queries queries;
    @Autowired Analytics analytics;
    @Autowired Store store;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired FollowUps crm;

    @Test void serverRestrictsListEvidenceHistoryAndCrm() {
        var a = queries.ask(new Query("全渠道",null,null,null,null,Channel.ALL,null,null,null));
        assertThat(a.filters().scope()).isEqualTo(Channel.BIKE);
        assertThat(a.filters().channel()).isEqualTo(Channel.BIKE);
        assertThat(a.summary().lines()).isEqualTo(703);
        assertThat(a.ranking()).allMatch(r -> r.channel()==Channel.BIKE);
        assertThatThrownBy(() -> queries.ask(new Query("仓储经销商",a.queryId(),null,null,null,null,null,null,null)))
            .isInstanceOfSatisfying(Problem.class, e -> assertThat(e.status).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> analytics.evidence(a,167)).isInstanceOf(Problem.class);
        var d = crm.prepare(new NewDraft(a.queryId(),531));
        var other = new Store(jdbc,mapper,new Access(Channel.VAR));
        assertThat(other.history()).isEmpty();
        assertThat(other.drafts()).isEmpty();
        assertThatThrownBy(() -> other.answer(a.queryId())).isInstanceOf(Problem.class);
        assertThatThrownBy(() -> other.lockedDraft(d.id())).isInstanceOf(Problem.class);
        assertThat(store.tasks()).isEmpty();
    }
}
