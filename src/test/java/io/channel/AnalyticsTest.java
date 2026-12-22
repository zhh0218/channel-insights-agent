package io.channel;

import static io.channel.Model.*;
import static org.assertj.core.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.DataAccessException;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AnalyticsTest {
    SalesView view;
    Analytics analytics;

    @BeforeAll void prepare() throws Exception {
        view = new SalesView();
        analytics = new Analytics(view, new Access(Channel.ALL));
    }

    @AfterAll void close() throws Exception { view.close(); }

    @Test void entireRankAndTotalsMatchIndependentDuckDb() throws Exception {
        var channels = Map.of("Specialty Bike Shop", Channel.BIKE, "Warehouse", Channel.WAREHOUSE,
                "Value Added Reseller", Channel.VAR, "ALL", Channel.ALL);
        var ranking = Files.readAllLines(Path.of("eval/declines.csv")).stream().skip(1)
            .map(line -> line.split(",")).toList();
        for (var line : Files.readAllLines(Path.of("eval/expected.csv")).subList(1, 5)) {
            var ref = line.split(",");
            var channel = channels.get(ref[0]);
            var report = analytics.run(new Filters(2013, 3, "USD", channel, 100, "BOTH", "DECLINE", Channel.ALL));
            var s = report.summary();
            var actual = List.of(s.lines(), s.previousCount(), s.currentCount(), s.commonCount(),
                    s.previous(), s.current(), s.yoy(), s.commonPrevious(), s.commonCurrent(), s.commonYoy(),
                    s.priorOnly(), s.currentOnly(), s.commonChange(), s.change());
            for (int i = 0; i < actual.size(); i++) {
                assertThat(new BigDecimal(actual.get(i).toString())).isEqualByComparingTo(ref[i + 1]);
            }
            var expected = ranking.stream().filter(r -> channel == Channel.ALL || ref[0].equals(r[0])).toList();
            assertThat(s.declining()).isEqualTo(expected.size());
            assertThat(report.ranking()).hasSize(expected.size());
            for (int i = 0; i < expected.size(); i++) {
                var row = report.ranking().get(i);
                var sql = expected.get(i);
                assertThat(row.rank()).isEqualTo(i + 1);
                assertThat(row.channel()).isEqualTo(channels.get(sql[0]));
                assertThat(row.resellerKey()).isEqualTo(Integer.parseInt(sql[1]));
                assertThat(row.decline()).isEqualByComparingTo(sql[2]);
                assertThat(row.previous()).isEqualByComparingTo(sql[3]);
                assertThat(row.current()).isEqualByComparingTo(sql[4]);
            }
        }
    }

    @Test void readerHasNoBaseTableOrUpdatePrivileges() {
        var db = view.jdbc().getJdbcTemplate();
        assertThatThrownBy(() -> db.queryForList("SELECT * FROM sales WHERE 1=0")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> db.update("UPDATE sales SET units=1 WHERE 1=0")).isInstanceOf(DataAccessException.class);
    }

    @Test void zeroBaseAndInconsistentCharts() {
        assertThat(Analytics.yoy(BigDecimal.ZERO, BigDecimal.ONE)).isNull();
        var data = analytics.run(new Filters(2012, 2, "CAD", Channel.VAR, 5, "BOTH", "DECLINE", Channel.ALL));
        assertThatThrownBy(() -> Analytics.verify(data.summary(), List.of())).isInstanceOf(Problem.class);
    }
}
