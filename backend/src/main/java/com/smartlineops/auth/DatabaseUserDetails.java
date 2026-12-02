package com.smartlineops.auth;

import java.util.List;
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
}
