package com.smartlineops.auth;

import java.util.List;
import com.smartlineops.api.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import java.util.UUID;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;

public class DatabaseUserDetails extends User {
    private static final long serialVersionUID = 1L;
    private final UUID userId;
    private final long authVersion;

    public DatabaseUserDetails(UUID userId, String username, String passwordHash, String role, boolean enabled, long authVersion) {
        super(username, passwordHash, enabled, true, true, true, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        this.userId = userId;
        this.authVersion = authVersion;
    }
    public UUID getUserId() { return userId; }
    public long getAuthVersion() { return authVersion; }

    /** 共同業務入口不可僅以帳號名稱重新解析身分；核對原 UUID、角色及授權版號。 */
    public static UUID requireCurrentUserId(JdbcTemplate jdbc, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof DatabaseUserDetails principal))
            throw ApiException.forbidden("登入身分已失效，請重新登入。");
        String role = principal.getAuthorities().iterator().next().getAuthority().substring(5);
        UUID id = jdbc.query("SELECT id FROM app_users WHERE id=? AND username=? AND enabled=true AND role=? AND auth_version=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null,
                principal.getUserId(), principal.getUsername(), role, principal.getAuthVersion());
        if (!principal.getUserId().equals(id)) throw ApiException.forbidden("登入權限已變更，請重新登入。");
        return id;
    }
}
