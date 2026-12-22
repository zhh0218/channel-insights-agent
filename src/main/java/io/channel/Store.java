package io.channel;

import static io.channel.Model.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class Store {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final Access access;

    Store(JdbcTemplate db, ObjectMapper mapper, Access access) {
        this.db = db;
        this.mapper = mapper;
        this.access = access;
    }

    static String id() { return UUID.randomUUID().toString(); }
    private String space() { return access.workspace(); }
    private Object time(Instant instant) { return instant.atOffset(ZoneOffset.UTC); }

    private String json(Object o) {
        try { return mapper.writeValueAsString(o); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot save workspace", e); }
    }

    private <T> T decode(String s, Class<T> type) {
        try { return mapper.readValue(s, type); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Invalid workspace data", e); }
    }

    private <T> List<T> list(Class<T> type, String sql, Object... params) {
        return db.query(sql, (rs, i) -> decode(rs.getString(1), type), params);
    }

    private <T> T one(Class<T> type, String sql, String key) {
        return list(type, sql, space(), key).stream().findFirst().orElseThrow(Problem::missing);
    }

    void save(Answer a) {
        var h = new History(a.queryId(), a.question(), a.filters(), a.createdAt(), a.status());
        db.update("INSERT INTO answers VALUES (?,?,?,?,?)", a.queryId(), space(), time(a.createdAt()), json(h), json(a));
    }

    Answer answer(String id) {
        var a = one(Answer.class, "SELECT payload FROM answers WHERE workspace=? AND id=?", id);
        access.check(a.filters());
        return a;
    }

    List<History> history() {
        return list(History.class, "SELECT history_json FROM answers WHERE workspace=? ORDER BY created_at DESC LIMIT 40", space());
    }

    void add(Draft draft) {
        access.requireWriter();
        db.update("INSERT INTO drafts VALUES (?,?,?,?)", draft.id(), space(), time(draft.updatedAt()), json(draft));
    }

    void save(Draft draft) {
        db.update("UPDATE drafts SET changed_at=?, payload=? WHERE id=? AND workspace=?",
            time(draft.updatedAt()), json(draft), draft.id(), space());
    }

    Draft lockedDraft(String id) {
        access.requireWriter();
        var d = one(Draft.class, "SELECT payload FROM drafts WHERE workspace=? AND id=? FOR UPDATE", id);
        access.resolve(d.channel());
        return d;
    }

    List<Draft> drafts() {
        if(!access.actor().canWrite()) return List.of();
        return list(Draft.class, "SELECT payload FROM drafts WHERE workspace=? ORDER BY changed_at DESC", space());
    }

    void add(Task task) {
        db.update("INSERT INTO crm_tasks VALUES (?,?,?,?,?)", task.id(), space(), task.draftId(), time(task.createdAt()), json(task));
    }

    Task task(String draftId) {
        return one(Task.class, "SELECT payload FROM crm_tasks WHERE workspace=? AND draft_id=?", draftId);
    }

    List<Task> tasks() {
        if(!access.actor().canWrite()) return List.of();
        return list(Task.class, "SELECT payload FROM crm_tasks WHERE workspace=? ORDER BY created_at DESC", space());
    }

    void record(CrossCheck check) {
        db.update("INSERT INTO cross_checks (query_id,workspace,passed,payload) VALUES (?,?,?,?)",
            check.queryId(), space(), check.status().equals("MATCH"), json(check));
    }

    List<CrossCheck> checks() {
        return list(CrossCheck.class, "SELECT payload FROM cross_checks WHERE workspace=? ORDER BY seq DESC LIMIT 40", space());
    }

    void ensureTrusted(String queryId) {
        // Serialize an explicit external verification with any follow-up that uses this snapshot.
        one(History.class, "SELECT history_json FROM answers WHERE workspace=? AND id=? FOR UPDATE", queryId);
        var blocked = db.queryForObject("SELECT COUNT(*) FROM cross_checks WHERE workspace=? AND query_id=? AND passed=FALSE",
                Integer.class, space(), queryId);
        if (blocked != null && blocked > 0) throw Problem.mismatch();
    }
}
