package io.channel;

import static io.channel.Model.*;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** One installation represents one sales workspace. Scope is supplied only at startup. */
@Component
class Access {
    private final Channel scope;
    Access(@Value("${channel.scope}") Channel scope) { this.scope = scope; }
    Channel scope() { return scope; }

    Channel resolve(Channel request) {
        if (request == Channel.ALL) return scope;
        if (scope != Channel.ALL && request != scope) {
            throw new Problem(HttpStatus.FORBIDDEN, "当前工作区无权查看该渠道。");
        }
        return request;
    }

    List<Channel> allowed() {
        return scope == Channel.ALL ? List.of(Channel.BIKE, Channel.VAR, Channel.WAREHOUSE) : List.of(scope);
    }

    void check(Filters f) {
        if (f.scope() != scope || resolve(f.channel()) != f.channel()) throw Problem.missing();
    }
}
