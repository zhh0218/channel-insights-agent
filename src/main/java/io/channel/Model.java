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
    enum Basis { YOY, QOQ }

    record Query(String question, String previousId, Integer year, Integer quarter, String currency,
                 Channel channel, Integer limit, String cohort, String sort, Metric metric, Basis basis,
                 BigDecimal minBase, Integer rank, Integer resellerKey) {
        Query(String question, String previousId, Integer year, Integer quarter, String currency,
              Channel channel, Integer limit, String cohort, String sort) {
            this(question, previousId, year, quarter, currency, channel, limit, cohort, sort, null, null, null, null, null);
        }
    }
    record Filters(int year, int quarter, String currency, Channel channel, int limit,
                   String cohort, String sort, Channel scope) {
        int firstMonth() { return 3 * quarter - 2; }
    }
    record Plan(Metric metric, String label, String measure, String direction, String unit, String denominator,
                String population, String orderBy, Basis basis, LocalDate priorStart, LocalDate priorEnd,
                LocalDate start, LocalDate end, BigDecimal minBase, Filters filters) {}
    record Focus(String listId, Integer resellerKey, Integer rank, String source, String originalQuestion) {}
    record Step(String stage, long elapsedMs, String detail) {}
    record Trace(Query input, IntentClient.Slots proposal, List<String> decisions, List<Step> steps, String dataset) {}
    record Replay(String queryId, boolean planMatched, boolean focusMatched, boolean resultMatched,
                  boolean datasetMatched, long elapsedMs) {}
    record Summary(int lines, int previousCount, int currentCount, int commonCount,
                   BigDecimal previous, BigDecimal current, BigDecimal yoy,
                   BigDecimal commonPrevious, BigDecimal commonCurrent, BigDecimal commonYoy,
                   BigDecimal priorOnly, BigDecimal currentOnly, BigDecimal commonChange,
                   BigDecimal change, int declining) {}
    record Volume(int orders, int units, BigDecimal amount, BigDecimal perOrder, BigDecimal perUnit) {}
    record Attribution(Volume previous, Volume current, BigDecimal ordersPct, BigDecimal unitsPct,
                       BigDecimal perOrderPct, BigDecimal perUnitPct, BigDecimal quantityEffect,
                       BigDecimal unitValueEffect, BigDecimal amountChange) {}
    record Ranked(int rank, int resellerKey, String name, Channel channel, BigDecimal previous,
                  BigDecimal current, BigDecimal decline, BigDecimal yoy, int previousOrders, int currentOrders,
                  int previousUnits, int currentUnits, BigDecimal score) {}
    record Month(int month, BigDecimal previous, BigDecimal current,
                 BigDecimal commonPrevious, BigDecimal commonCurrent) {}
    record Report(Summary summary, List<Ranked> ranking, List<Month> monthly, Attribution attribution,
                  int eligibleCount, int excludedZeroBase) {}
    record Answer(String status, String queryId, String previousId, String question, String answer,
                  Filters filters, Summary summary, List<Ranked> ranking, List<Month> monthly,
                  long elapsedMs, Instant createdAt, Integer focusKey, Intent intent, Plan plan, Focus focus,
                  Trace trace, Attribution attribution, int eligibleCount, int excludedZeroBase) {}
    record Line(LocalDate date, String orderId, int line, int productKey, int units, BigDecimal amount) {}
    record Evidence(String queryId, Ranked customer, Filters filters, List<Line> lines,
                    String source, String checksum, boolean verified, Attribution attribution, Plan plan) {}
    record History(String queryId, String question, Filters filters, Instant createdAt, String status) {}
    record NewDraft(String queryId, int resellerKey) {}
    record Edit(int version, String owner, LocalDate dueDate, String note) {}
    record Confirm(int version, boolean confirmed) {}
    record Revision(int version) {}
    record Binding(String listId, String originalQuestion, String question, Metric metric, int rank, BigDecimal score,
                   BigDecimal previous, BigDecimal current, List<String> orders, String dataset) {}
    record Draft(String id, String queryId, int resellerKey, String name, Channel channel, String currency,
                 BigDecimal decline, String owner, LocalDate dueDate, String note, int version, String status,
                 Instant updatedAt, String taskId, Binding binding) {}
    record Task(String id, String draftId, String queryId, int resellerKey, String name, String owner,
                LocalDate dueDate, String note, int version, Instant createdAt, Binding binding) {}
    record Intent(String provider, String model, String action, long elapsedMs, Integer inputTokens,
                  Integer outputTokens, BigDecimal estimatedCny, String warning) {}
    record CrossCheck(String queryId, String status, String message, long elapsedMs, Instant createdAt,
                      String mode, String requested, String returnedPlan, List<String> compared, String upstreamThread) {}
    enum Role { MANAGER, SALES, ANALYST }
    record Actor(String org, String username, Role role, Channel scope, boolean authenticated) {
        boolean canWrite() { return role != Role.ANALYST; }
    }
    record Workspace(Channel scope, List<Channel> channels, List<History> history, List<Draft> drafts,
                     List<Task> tasks, String intentMode, boolean dataAgentEnabled, List<CrossCheck> checks,
                     LocalDate today, Actor actor) {}
}
