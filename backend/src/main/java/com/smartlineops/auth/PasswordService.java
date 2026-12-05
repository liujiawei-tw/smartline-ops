package com.smartlineops.auth;

import java.util.UUID;
import com.smartlineops.api.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PasswordService {

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;

    public void changePassword(Authentication authentication, String currentPassword, String newPassword) {
        if (!PasswordPolicy.accepts(newPassword)) throw ApiException.invalid("新密碼請輸入 1–4 個字元，不限字母、數字或符號。");
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof DatabaseUserDetails principal)) {
            throw ApiException.forbidden("登入身分已失效，請重新登入。");
        }
        // 綁定原帳號 UUID 及憑證版號，不得讓同名重建帳號或過期 session 修改密碼。
        String currentHash = jdbcTemplate.query("SELECT password_hash FROM app_users WHERE id=? AND enabled=true AND auth_version=?",
                rs -> rs.next() ? rs.getString(1) : null, principal.getUserId(), principal.getAuthVersion());
        if (currentHash == null || currentPassword == null || !passwordEncoder.matches(currentPassword, currentHash)) {
            throw ApiException.forbidden("目前密碼不正確，請重新輸入。");
        }
        // 比對原雜湊後更新，避免另一個已完成的密碼變更被過期請求覆蓋。
        // 單一 SQL 同時完成憑證版號更新及稽核；稽核失敗時不會留下部分成功的密碼變更。
        int updated = jdbcTemplate.update("""
                WITH changed AS (
                    UPDATE app_users SET password_hash=?,auth_version=auth_version+1,updated_at=now()
                     WHERE id=? AND enabled=true AND auth_version=? AND password_hash=? RETURNING id
                )
                INSERT INTO user_account_events(id,actor_user_id,target_user_id,action)
                SELECT ?,id,id,'CHANGE_PASSWORD' FROM changed
                """, passwordEncoder.encode(newPassword), principal.getUserId(), principal.getAuthVersion(), currentHash, UUID.randomUUID());
        if (updated != 1) throw ApiException.conflict("密碼已變更，請重新登入後再試。");
    }
}
