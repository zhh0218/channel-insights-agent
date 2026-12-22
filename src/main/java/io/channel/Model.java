package io.channel;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

final class Model {
    private Model() {}

    enum Channel {
        ALL("全渠道"), BIKE("专业自行车店"), VAR("增值经销商"), WAREHOUSE("仓储经销商");

        final String label;
        Channel(String label) { this.label = label; }
    }

    record Query(String question, String previousId, Integer year, Integer quarter, String currency,
                 Channel channel, Integer limit, String cohort, String sort) {}
    record Filters(int year, int quarter, String currency, Channel channel, int limit,
                   String cohort, String sort, Channel scope) {
        int firstMonth() { return 3 * quarter - 2; }
    }
    record Summary(int lines, int previousCount, int currentCount, int commonCount,
                   BigDecimal previous, BigDecimal current, BigDecimal yoy,
                   BigDecimal commonPrevious, BigDecimal commonCurrent, BigDecimal commonYoy,
                   BigDecimal priorOnly, BigDecimal currentOnly, BigDecimal commonChange,
                   BigDecimal change, int declining) {}
    record Ranked(int rank, int resellerKey, String name, Channel channel, BigDecimal previous,
                  BigDecimal current, BigDecimal decline, BigDecimal yoy, int previousOrders, int currentOrders) {}
    record Month(int month, BigDecimal previous, BigDecimal current,
                 BigDecimal commonPrevious, BigDecimal commonCurrent) {}
    record Report(Summary summary, List<Ranked> ranking, List<Month> monthly) {}
    record Answer(String status, String queryId, String previousId, String question, String answer,
                  Filters filters, Summary summary, List<Ranked> ranking, List<Month> monthly,
                  long elapsedMs, Instant createdAt, Integer focusKey, Intent intent) {}
    record Line(LocalDate date, String orderId, int line, int productKey, int units, BigDecimal amount) {}
    record Evidence(String queryId, Ranked customer, Filters filters, List<Line> lines,
                    String source, String checksum, boolean verified) {}
    record History(String queryId, String question, Filters filters, Instant createdAt, String status) {}
    record NewDraft(String queryId, int resellerKey) {}
    record Edit(int version, String owner, LocalDate dueDate, String note) {}
    record Confirm(int version, boolean confirmed) {}
    record Revision(int version) {}
    record Draft(String id, String queryId, int resellerKey, String name, Channel channel, String currency,
                 BigDecimal decline, String owner, LocalDate dueDate, String note, int version, String status,
                 Instant updatedAt, String taskId) {}
    record Task(String id, String draftId, String queryId, int resellerKey, String name, String owner,
                LocalDate dueDate, String note, int version, Instant createdAt) {}
    record Intent(String provider, String model, String action, long elapsedMs, Integer inputTokens,
                  Integer outputTokens, BigDecimal estimatedCny, String warning) {}
    record CrossCheck(String queryId, String status, String message, long elapsedMs, Instant createdAt) {}
    record Workspace(Channel scope, List<Channel> channels, List<History> history, List<Draft> drafts,
                     List<Task> tasks, String intentMode, boolean dataAgentEnabled, List<CrossCheck> checks,
                     LocalDate today) {}
}
