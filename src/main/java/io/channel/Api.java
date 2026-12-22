package io.channel;

import static io.channel.Model.*;

import java.time.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping("/api")
class Api {
    private final Access access;
    private final Store store;
    private final Queries queries;
    private final Analytics analytics;
    private final FollowUps crm;
    private final IntentClient intent;
    private final DataAgent dataAgent;
    private final Clock clock;
    private final Accounts accounts;
    private final SessionGuard guard;

    Api(Access access, Store store, Queries queries, Analytics analytics, FollowUps crm, IntentClient intent,
        DataAgent dataAgent, Clock clock, Accounts accounts, SessionGuard guard) {
        this.accounts=accounts;
        this.guard=guard;
        this.access = access;
        this.store = store;
        this.queries = queries;
        this.analytics = analytics;
        this.crm = crm;
        this.intent = intent;
        this.dataAgent = dataAgent;
        this.clock = clock;
    }

    @GetMapping("/health")
    Map<String, String> health() { return Map.of("status", "UP"); }

    @PostMapping("/login")
    Actor login(@RequestBody Accounts.Credentials input, HttpServletRequest req) {
        var actor=accounts.authenticate(input);
        var old=req.getSession(false);
        if(old!=null) old.invalidate();
        req.getSession(true).setAttribute(SessionGuard.ACTOR,actor);
        access.enter(actor);
        return actor;
    }

    @PostMapping("/logout")
    Map<String,Boolean> logout(HttpServletRequest req) {
        var session=req.getSession(false);
        if(session!=null) session.invalidate();
        return Map.of("signedOut",true);
    }

    @GetMapping("/audit")
    Object audit() { return guard.recent(); }

    @GetMapping("/workspace")
    Workspace workspace() {
        return new Workspace(access.scope(), access.allowed(), store.history(), store.drafts(), store.tasks(),
            intent.mode(), dataAgent.enabled(), store.checks(), LocalDate.now(clock),access.actor());
    }

    @PostMapping("/query")
    Answer ask(@RequestBody Query query,HttpServletRequest req) {
        var a=queries.ask(query);
        req.setAttribute("auditRef",a.queryId());
        return a;
    }

    @GetMapping("/queries/{id}")
    Answer snapshot(@PathVariable String id) { return store.answer(id); }

    @GetMapping("/queries/{id}/evidence/{key}")
    Evidence evidence(@PathVariable String id, @PathVariable int key) {
        return analytics.evidence(store.answer(id), key);
    }

    @PostMapping("/queries/{id}/replay")
    Replay replay(@PathVariable String id) { return queries.replay(id); }

    record Verification(boolean confirmed,String mode) {}

    @PostMapping("/queries/{id}/verify")
    CrossCheck verify(@PathVariable String id, @RequestBody Verification body) {
        access.requireManager();
        if (!body.confirmed()) throw Problem.bad("请确认调用外部 DataAgent。");
        return dataAgent.verify(id,body.mode());
    }

    @PostMapping("/drafts")
    Draft prepare(@RequestBody NewDraft input,HttpServletRequest req) {
        access.requireWriter();
        var d=crm.prepare(input);
        req.setAttribute("auditRef",d.id());
        return d;
    }

    @PutMapping("/drafts/{id}")
    Draft save(@PathVariable String id, @RequestBody Edit input) { return crm.edit(id, input); }

    @PostMapping("/drafts/{id}/cancel")
    Draft cancel(@PathVariable String id, @RequestBody Revision input) { return crm.cancel(id, input); }

    @PostMapping("/drafts/{id}/confirm")
    Task confirm(@PathVariable String id, @RequestBody Confirm input) { return crm.confirm(id, input); }

    @ExceptionHandler(Problem.class)
    ResponseEntity<?> problem(Problem e) {
        return ResponseEntity.status(e.status).body(Map.of("message", e.getMessage(), "status", e.status.value()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> malformed() {
        return ResponseEntity.badRequest().body(Map.of("message", "请求字段、日期或渠道不正确。", "status", 400));
    }
}
