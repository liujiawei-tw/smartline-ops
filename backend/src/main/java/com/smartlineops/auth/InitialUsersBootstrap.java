package com.smartlineops.auth;

import java.util.UUID;

import com.smartlineops.config.SmartLineOpsProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Order(0)
@RequiredArgsConstructor
public class InitialUsersBootstrap implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final SmartLineOpsProperties properties;

    @Value("${INITIAL_ENGINEER_PASSWORD:}")
    private String initialEngineerPassword;

    @Value("${INITIAL_VIEWER_PASSWORD:}")
    private String initialViewerPassword;

    @Override
    public void run(ApplicationArguments args) {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM app_users", Integer.class);
        // 僅在空資料庫建立初始帳號，服務重啟時不重設既有憑證。
        if (count != null && count > 0) {
            return;
        }
        String initialAdminPassword = properties.getSecurity().getInitialAdminPassword();
        if (!validPassword(initialAdminPassword) || !validPassword(initialEngineerPassword) || !validPassword(initialViewerPassword)) {
            throw new IllegalStateException("首次啟動請為 admin、engineer、viewer 各設定至少 16 字元的初始密碼。");
        }
        insert("admin", "ADMIN", initialAdminPassword);
        insert("engineer", "ENGINEER", initialEngineerPassword);
        insert("viewer", "VIEWER", initialViewerPassword);
    }

    private boolean validPassword(String value) { return value != null && value.length() >= 16; }

    private void insert(String username, String role, String password) {
        jdbcTemplate.update("INSERT INTO app_users(id, username, password_hash, role, enabled) VALUES (?, ?, ?, ?, true)",
                UUID.randomUUID(), username, passwordEncoder.encode(password), role);
    }
}
