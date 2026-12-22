package io.channel;

import static io.channel.Model.*;

import java.time.Clock;
import java.time.LocalDate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class FollowUps {
    private final Store store;
    private final Analytics analytics;
    private final Clock clock;

    FollowUps(Store store, Analytics analytics, Clock clock) {
        this.store = store;
        this.analytics = analytics;
        this.clock = clock;
    }

    Draft prepare(NewDraft input) {
        if (input.queryId() == null || input.resellerKey() <= 0) throw Problem.bad("请选择有效查询和经销商。");
        var evidence = checked(input.queryId(), input.resellerKey());
        var r = evidence.customer();
        var draft = new Draft(Store.id(), input.queryId(), r.resellerKey(), r.name(), r.channel(),
            evidence.filters().currency(), r.decline(), "", null,
            evidence.plan().metric().up()?"本期有哪些产品或补货策略带来了增长？哪些经验可以延续？":
            "两期均有下单。近期补货节奏和产品组合有哪些调整？", 1, "DRAFT", clock.instant(), null, binding(evidence));
        store.add(draft);
        return draft;
    }

    Draft edit(String id, Edit input) {
        var old = editable(id, input.version());
        String owner = clean(input.owner(), 40), note = clean(input.note(), 800);
        if (owner.contains("\n") || owner.contains("\r")) throw Problem.bad("负责人须为单行文本。");
        if (input.dueDate() != null && input.dueDate().isBefore(LocalDate.now(clock))) {
            throw Problem.bad("到期日不能早于今天。");
        }
        var saved = new Draft(old.id(), old.queryId(), old.resellerKey(), old.name(), old.channel(),
                old.currency(), old.decline(), owner, input.dueDate(), note, old.version() + 1,
                "DRAFT", clock.instant(), null, old.binding());
        store.save(saved);
        return saved;
    }

    Draft cancel(String id, Revision revision) {
        var old = editable(id, revision.version());
        var saved = transition(old, "CANCELLED", old.version() + 1, null);
        store.save(saved);
        return saved;
    }

    Task confirm(String id, Confirm input) {
        if (!input.confirmed()) throw Problem.bad("需要明确确认，尚未写入模拟 CRM。");
        var d = store.lockedDraft(id);
        requireVersion(d, input.version());
        if ("SUBMITTED".equals(d.status())) return store.task(id);
        if (!"DRAFT".equals(d.status())) throw Problem.conflict("草稿已撤回。");
        if (d.owner().isBlank() || d.note().isBlank() || d.dueDate() == null || d.dueDate().isBefore(LocalDate.now(clock))) {
            throw Problem.bad("请先填写负责人、有效到期日和回访问题，再保存草稿。");
        }
        var live = checked(d.queryId(), d.resellerKey());
        if (!binding(live).equals(d.binding()) || !live.customer().name().equals(d.name()) || !live.customer().decline().equals(d.decline())
                || live.customer().channel() != d.channel() || !live.filters().currency().equals(d.currency())) {
            throw Problem.mismatch();
        }
        var task = new Task(Store.id(), id, d.queryId(), d.resellerKey(), d.name(), d.owner(), d.dueDate(),
                d.note(), d.version(), clock.instant(), d.binding());
        store.add(task);
        store.save(transition(d, "SUBMITTED", d.version(), task.id()));
        return task;
    }

    private Binding binding(Evidence evidence) {
        var a=store.answer(evidence.queryId());
        var r=evidence.customer();
        return new Binding(a.focus().listId(),a.focus().originalQuestion(),a.question(),a.plan().metric(),
            r.rank(),r.score(),r.previous(),r.current(),evidence.lines().stream().map(Line::orderId).distinct().toList(),
            evidence.checksum());
    }

    private Evidence checked(String queryId, int key) {
        store.ensureTrusted(queryId);
        var a = store.answer(queryId);
        if (a.summary() == null) throw Problem.bad("请先完成销售查询。");
        if(a.focus()==null || a.trace()==null) throw Problem.conflict("请重新查询以绑定新版交易证据。");
        if(!a.focus().listId().equals(a.queryId())) {
            store.ensureTrusted(a.focus().listId());
            var origin=store.answer(a.focus().listId());
            if (!origin.ranking().equals(a.ranking()) || !origin.plan().equals(a.plan())) throw Problem.mismatch();
        }
        if(a.focusKey()!=null && (a.focusKey()!=key || !a.focusKey().equals(a.focus().resellerKey())))
            throw Problem.conflict("指定客户与本轮焦点不匹配。");
        analytics.recheck(a);
        return analytics.evidence(a, key);
    }

    private Draft transition(Draft old, String status, int version, String taskId) {
        return new Draft(old.id(), old.queryId(), old.resellerKey(), old.name(), old.channel(), old.currency(),
                old.decline(), old.owner(), old.dueDate(), old.note(), version, status, clock.instant(), taskId, old.binding());
    }

    private Draft editable(String id, int version) {
        var d = store.lockedDraft(id);
        requireVersion(d, version);
        if (!"DRAFT".equals(d.status())) throw Problem.conflict("该草稿已提交或撤回。");
        return d;
    }

    private void requireVersion(Draft d, int version) {
        if (version != d.version()) throw Problem.conflict("草稿版本已过期，请刷新后重新核对。");
    }

    private String clean(String input, int max) {
        if (input == null) return "";
        if (input.length() > max) throw Problem.bad("输入过长，最多允许 " + max + " 字。");
        return input.strip();
    }
}
