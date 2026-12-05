package com.smartlineops.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.auth.UserManagementDtos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class UserManagementService {
    private static final Set<String> ROLES = Set.of("ADMIN", "ENGINEER", "OPERATOR");
    private static final String COLUMNS = "id,username,role,enabled,auth_version,created_at,updated_at";
    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;

    public ApiDtos.PageResponse<ManagedUser> list(int page, int size, String query, Authentication authentication) {
        requireAdmin(authentication);
        actorId(authentication, false);
        if (page < 0 || size < 1 || size > 100 || (query != null && query.length() > 80)) throw ApiException.invalid("查詢條件超出允許範圍。");
        String search = query == null ? "" : query.trim();
        Long total = jdbcTemplate.queryForObject("SELECT count(*) FROM app_users WHERE position(lower(?) in lower(username))>0", Long.class, search);
        List<ManagedUser> items = jdbcTemplate.query("SELECT " + COLUMNS + " FROM app_users WHERE position(lower(?) in lower(username))>0 ORDER BY created_at,id LIMIT ? OFFSET ?",
                this::row, search, size, (long) page * size);
        long count = total == null ? 0 : total;
        return new ApiDtos.PageResponse<>(items, page, size, count, count == 0 ? 0 : (int) Math.ceil((double) count / size));
    }

    public ManagedUser create(UserCreate request, Authentication authentication) {
        requireAdmin(authentication);
        if (request == null || request.username() == null || !request.username().matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) {
            throw ApiException.invalid("帳號限 1–80 個英文字母、數字、句點、底線或連字號，且須以英文字母或數字開頭。");
        }
        validateRole(request.role());
        validatePassword(request.password());
        try {
            return transactionTemplate.execute(status -> {
                lockManagement();
                UUID actor = actorId(authentication);
                UUID id = UUID.randomUUID();
                jdbcTemplate.update("INSERT INTO app_users(id,username,password_hash,role,enabled) VALUES (?,?,?,?,true)",
                        id, request.username(), passwordEncoder.encode(request.password()), request.role());
                audit(actor, id, "CREATE", null, request.role(), null, true);
                return get(id, false);
            });
        } catch (DuplicateKeyException exception) {
            throw ApiException.conflict("此帳號已存在，請使用其他帳號名稱。");
        }
    }

    public ManagedUser update(UUID id, UserUpdate request, Authentication authentication) {
        requireAdmin(authentication);
        if (request == null || request.version() == null || request.enabled() == null) throw ApiException.invalid("版本、角色及啟用狀態為必填。");
        validateRole(request.role());
        return transactionTemplate.execute(status -> {
            // 所有管理異動共用交易鎖，避免兩位管理員同時操作後留下零個啟用中的管理員。
            lockManagement();
            UUID actor = actorId(authentication);
            ManagedUser current = get(id, true);
            checkVersion(current, request.version());
            boolean removesAdmin = current.enabled() && "ADMIN".equals(current.role())
                    && (!request.enabled() || !"ADMIN".equals(request.role()));
            if (actor.equals(id) && (!request.enabled() || !"ADMIN".equals(request.role()))) {
                throw ApiException.conflict("不能停用自己或移除自己的管理員權限。");
            }
            if (removesAdmin) {
                Integer administrators = jdbcTemplate.queryForObject("SELECT count(*) FROM app_users WHERE enabled=true AND role='ADMIN'", Integer.class);
                if (administrators == null || administrators <= 1) throw ApiException.conflict("至少必須保留一個啟用中的管理員帳號。");
            }
            if (current.role().equals(request.role()) && current.enabled() == request.enabled()) return current;
            int changed = jdbcTemplate.update("UPDATE app_users SET role=?,enabled=?,auth_version=auth_version+1,updated_at=now() WHERE id=? AND auth_version=?",
                    request.role(), request.enabled(), id, current.version());
            if (changed != 1) throw ApiException.conflict("帳號資料已更新，請重新載入。");
            audit(actor, id, "UPDATE", current.role(), request.role(), current.enabled(), request.enabled());
            return get(id, false);
        });
    }

    public ManagedUser resetPassword(UUID id, PasswordReset request, Authentication authentication) {
        requireAdmin(authentication);
        if (request == null || request.version() == null) throw ApiException.invalid("帳號版本為必填。");
        validatePassword(request.newPassword());
        return transactionTemplate.execute(status -> {
            lockManagement();
            UUID actor = actorId(authentication);
            if (actor.equals(id)) throw ApiException.invalid("請使用右上角「更改密碼」修改自己的密碼。");
            ManagedUser current = get(id, true);
            checkVersion(current, request.version());
            int changed = jdbcTemplate.update("UPDATE app_users SET password_hash=?,auth_version=auth_version+1,updated_at=now() WHERE id=? AND auth_version=?",
                    passwordEncoder.encode(request.newPassword()), id, current.version());
            if (changed != 1) throw ApiException.conflict("帳號資料已更新，請重新載入。");
            audit(actor, id, "RESET_PASSWORD", current.role(), current.role(), current.enabled(), current.enabled());
            return get(id, false);
        });
    }

    public void delete(UUID id, UserDelete request, Authentication authentication) {
        requireAdmin(authentication);
        if (request == null || request.version() == null) throw ApiException.invalid("帳號版本與確認名稱為必填。");
        transactionTemplate.execute(status -> {
            lockManagement();
            UUID actor = actorId(authentication);
            ManagedUser current = get(id, true);
            checkVersion(current, request.version());
            if (actor.equals(id)) throw ApiException.conflict("不能永久刪除目前登入的管理員帳號。");
            if (!current.username().equals(request.usernameConfirmation())) throw ApiException.invalid("確認帳號名稱不一致。");
            if (current.enabled() && "ADMIN".equals(current.role())) {
                Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM app_users WHERE enabled=true AND role='ADMIN'", Integer.class);
                if (count == null || count <= 1) throw ApiException.conflict("至少必須保留一個啟用中的管理員帳號。");
            }
            jdbcTemplate.update("INSERT INTO deleted_user_accounts(id,username,role,deleted_by) VALUES (?,?,?,?)", id, current.username(), current.role(), actor);
            // 刪除登入身分前保存每筆歷史資料的原始關聯，資料本體及稽核不刪除。
            for (String[] reference : List.of(new String[]{"maintenance_incidents", "assigned_user_id"},
                    new String[]{"maintenance_records", "created_by"}, new String[]{"chat_sessions", "user_id"},
                    new String[]{"maintenance_drafts", "user_id"}, new String[]{"diagnosis_feedback", "submitted_by"},
                    new String[]{"knowledge_documents", "uploaded_by"}, new String[]{"maintenance_activity", "actor_user_id"})) {
                jdbcTemplate.update("INSERT INTO deleted_user_references(deleted_user_id,table_name,column_name,row_id) SELECT ?,?,?,id FROM "
                        + reference[0] + " WHERE " + reference[1] + "=?", id, reference[0], reference[1], id);
            }
            jdbcTemplate.update("UPDATE maintenance_activity SET actor_username_snapshot=? WHERE actor_user_id=?", current.username(), id);
            audit(actor, id, "DELETE", current.role(), null, current.enabled(), false);
            int changed = jdbcTemplate.update("DELETE FROM app_users WHERE id=? AND auth_version=?", id, current.version());
            if (changed != 1) throw ApiException.conflict("帳號資料已更新，請重新載入。");
            return null;
        });
    }

    private ManagedUser get(UUID id, boolean lock) {
        List<ManagedUser> users = jdbcTemplate.query("SELECT " + COLUMNS + " FROM app_users WHERE id=?" + (lock ? " FOR UPDATE" : ""), this::row, id);
        if (users.isEmpty()) throw ApiException.notFound("找不到指定使用者。");
        return users.getFirst();
    }

    private ManagedUser row(ResultSet rs, int index) throws SQLException {
        return new ManagedUser(rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("role"), rs.getBoolean("enabled"),
                rs.getLong("auth_version"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    private void lockManagement() {
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtext('smartlineops.user-management'))", (ResultSetExtractor<Void>) rs -> null);
    }

    private UUID actorId(Authentication authentication) { return actorId(authentication, true); }

    private UUID actorId(Authentication authentication, boolean lock) {
        if (!(authentication.getPrincipal() instanceof DatabaseUserDetails principal))
            throw ApiException.forbidden("管理員登入身分已失效，請重新登入。");
        // 等待管理交易鎖後再核對原帳號及版本，避免同名重建或權限變更後執行舊要求。
        UUID id = jdbcTemplate.query("SELECT id FROM app_users WHERE id=? AND username=? AND role='ADMIN' AND enabled=true AND auth_version=?"
                        + (lock ? " FOR UPDATE" : ""),
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, principal.getUserId(), principal.getUsername(), principal.getAuthVersion());
        if (id == null) throw ApiException.forbidden("管理員權限已失效，請重新登入。");
        return id;
    }

    private void audit(UUID actor, UUID target, String action, String previousRole, String newRole, Boolean previousEnabled, Boolean newEnabled) {
        jdbcTemplate.update("""
                INSERT INTO user_account_events(id,actor_user_id,target_user_id,action,previous_role,new_role,previous_enabled,new_enabled)
                VALUES (?,?,?,?,?,?,?,?)
                """, UUID.randomUUID(), actor, target, action, previousRole, newRole, previousEnabled, newEnabled);
    }

    private void requireAdmin(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || authentication.getAuthorities().stream()
                .noneMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"))) throw ApiException.forbidden("此操作僅限管理員。");
    }
    private void validateRole(String role) { if (role == null || !ROLES.contains(role)) throw ApiException.invalid("角色必須為 ADMIN、ENGINEER 或 OPERATOR。"); }
    private void validatePassword(String value) { if (!PasswordPolicy.accepts(value)) throw ApiException.invalid("密碼請輸入 1–4 個字元，不限字元種類。"); }
    private void checkVersion(ManagedUser current, long version) { if (version < 0 || current.version() != version) throw ApiException.conflict("帳號資料已更新，請重新載入。"); }
}
