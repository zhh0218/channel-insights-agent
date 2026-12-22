package io.channel;

import static io.channel.Model.*;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** The servlet filter installs a verified account for exactly one request. */
@Component
class Access {
    private final Actor local;
    private final ThreadLocal<Actor> current=new ThreadLocal<>();

    Access(@Value("${channel.scope}") Channel scope) {
        local=new Actor("local","demo",Role.MANAGER,scope,false);
    }

    void enter(Actor actor) { current.set(actor); }
    void leave() { current.remove(); }
    Actor actor() { return current.get()==null?local:current.get(); }
    Channel scope() { return actor().scope(); }

    String workspace() {
        var a=actor();
        return a.authenticated()?a.org()+"/"+a.username()+"/"+a.scope():scope().name();
    }

    void requireManager() {
        if(actor().role()!=Role.MANAGER) throw new Problem(HttpStatus.FORBIDDEN,"此操作仅对组织经理开放。");
    }

    void requireWriter() {
        if(!actor().canWrite()) throw new Problem(HttpStatus.FORBIDDEN,"分析员只能查询和复核交易证据。");
    }

    Channel resolve(Channel request) {
        if(request==Channel.ALL) return scope();
        if(scope()!=Channel.ALL && request!=scope()) throw new Problem(HttpStatus.FORBIDDEN,"当前账号无权查看该渠道。");
        return request;
    }

    List<Channel> allowed() {
        return scope()==Channel.ALL ? List.of(Channel.BIKE,Channel.VAR,Channel.WAREHOUSE):List.of(scope());
    }

    void check(Filters f) {
        if(f.scope()!=scope() || resolve(f.channel())!=f.channel()) throw Problem.missing();
    }
}
