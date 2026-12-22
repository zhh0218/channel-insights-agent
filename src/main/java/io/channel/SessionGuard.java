package io.channel;

import static io.channel.Model.*;
import jakarta.servlet.http.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;

/** Bind account context before a controller method. No trust in client-supplied role, org or channel grants. */
@Component
class SessionGuard implements WebMvcConfigurer, HandlerInterceptor {
    static final String ACTOR=SessionGuard.class.getName()+".actor";
    private final Access access;
    private final Accounts accounts;
    private final JdbcTemplate db;
    private final Clock clock;
    SessionGuard(Access access,Accounts accounts,JdbcTemplate db,Clock clock) {
        this.access=access; this.accounts=accounts; this.db=db; this.clock=clock;
    }

    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override public boolean preHandle(HttpServletRequest req,HttpServletResponse res,Object handler) {
        if(!(handler instanceof HandlerMethod method) || method.getBeanType()!=Api.class) return true;
        res.setHeader("Cache-Control","no-store");
        String op=method.getMethod().getName();
        if(op.equals("health")) return true;
        req.setAttribute("op",op);
        if(!accounts.enabled() || op.equals("login")) return true;
        var session=req.getSession(false);
        if(session==null || !(session.getAttribute(ACTOR) instanceof Actor a)) {
            audit(null,op,null,401);
            throw Accounts.unauthorized();
        }
        access.enter(a);
        return true;
    }

    @Override public void afterCompletion(HttpServletRequest req,HttpServletResponse res,Object handler,Exception ex) {
        try {
            String op=(String) req.getAttribute("op");
            if(op==null) return;
            var a=access.actor();
            if(op.equals("login") && res.getStatus()!=200) a=null;
            Object ref=req.getAttribute("auditRef");
            if(ref==null && req.getAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)
                    instanceof Map<?,?> path) ref=path.get("id");
            audit(a,op,ref==null?null:ref.toString(),ex==null?res.getStatus():500);
        } finally { access.leave(); }
    }

    private void audit(Actor actor,String operation,String id,int status) {
        db.update("""
            INSERT INTO access_log(at_time,org,username,user_role,channel,operation,resource_id,http_status)
            VALUES(?,?,?,?,?,?,?,?)
            """,clock.instant().atOffset(ZoneOffset.UTC),actor==null?"-":actor.org(),actor==null?"-":actor.username(),
                actor==null?"-":actor.role().name(),actor==null?"-":actor.scope().name(),operation,
                id!=null && id.matches("[a-fA-F0-9-]{36}")?id:null,status);
    }

    List<Map<String,Object>> recent() {
        access.requireManager();
        return db.queryForList("""
            SELECT seq, at_time, username, user_role, channel, operation, resource_id, http_status
            FROM access_log WHERE org=? ORDER BY seq DESC LIMIT 100
            """,access.actor().org());
    }
}
