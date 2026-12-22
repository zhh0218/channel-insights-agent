package io.channel;

import static io.channel.Model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class Accounts {
    record Credentials(String org,String username,String password) {}
    private record Entry(String org,String username,Role role,Channel scope,String salt,String digest) {}
    private final Map<String,Entry> entries=new HashMap<>();

    Accounts(@Value("${channel.accounts-file}") String file, ObjectMapper mapper, Access access) throws IOException {
        if(file.isBlank()) return;
        for(var e:mapper.readValue(Path.of(file).toFile(),Entry[].class)) {
            if(!e.org().matches("[a-zA-Z0-9_-]{1,40}") || !e.username().matches("[a-zA-Z0-9_-]{1,40}")
                || e.scope()==null || (access.scope()!=Channel.ALL && e.scope()!=access.scope()) || e.role()==null || Base64.getDecoder().decode(e.salt()).length<16
                || Base64.getDecoder().decode(e.digest()).length!=32
                || entries.putIfAbsent(e.org()+"/"+e.username(),e)!=null) throw new IOException("Invalid account config");
        }
        if(entries.isEmpty()) throw new IOException("Empty account config");
    }

    boolean enabled() { return !entries.isEmpty(); }

    Actor authenticate(Credentials input) {
        if(!enabled()) throw Problem.bad("当前为单人演示。");
        if(input.org()==null || input.username()==null || input.password()==null || input.password().length()>256)
            throw unauthorized();
        var e=entries.get(input.org()+"/"+input.username());
        var target=e==null?entries.values().iterator().next():e;
        var spec=new PBEKeySpec(input.password().toCharArray(),Base64.getDecoder().decode(target.salt()),600000,256);
        try {
            byte[] actual=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            if(!MessageDigest.isEqual(actual,Base64.getDecoder().decode(target.digest())) || e==null) throw unauthorized();
            return new Actor(e.org(),e.username(),e.role(),e.scope(),true);
        } catch(GeneralSecurityException ex) { throw new IllegalStateException(ex); }
        finally { spec.clearPassword(); }
    }

    static Problem unauthorized() { return new Problem(HttpStatus.UNAUTHORIZED,"请使用有效的组织和账号登录。"); }
}
