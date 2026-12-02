package com.smartlineops.mcp;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.smartlineops.auth.DatabaseUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class McpUserScopeRegistry {

    private static final long VALID_SECONDS = 120;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<String, UserScope> scopes = new ConcurrentHashMap<>();
    private final JdbcTemplate jdbcTemplate;

    public String issue(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof DatabaseUserDetails principal)) throw new IllegalArgumentException("需要資料庫驗證的使用者。");
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String role = authentication.getAuthorities().stream().map(authority -> authority.getAuthority())
                .filter(authority -> authority.startsWith("ROLE_")).map(authority -> authority.substring(5)).findFirst().orElse("VIEWER");
        scopes.put(token, new UserScope(authentication.getName(), role, principal.getAuthVersion(), Instant.now().plusSeconds(VALID_SECONDS)));
        return token;
    }

    public boolean isValid(String token) {
        if (token == null || token.isBlank()) return false;
        UserScope scope = scopes.get(token);
        if (scope == null) return false;
        if (scope.expiresAt().isBefore(Instant.now())) {
            scopes.remove(token);
            return false;
        }
        // 短效 scope 也綁憑證版號，避免已撤銷的 session 透過先前工具授權繼續操作。
        Integer active = jdbcTemplate.queryForObject("SELECT count(*) FROM app_users WHERE username=? AND role=? AND enabled=true AND auth_version=?",
                Integer.class, scope.username(), scope.role(), scope.authVersion());
        return active != null && active == 1;
    }

    private record UserScope(String username, String role, long authVersion, Instant expiresAt) { }
}
