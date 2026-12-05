package com.smartlineops.auth;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.smartlineops.api.ApiException;
import com.smartlineops.auth.UserManagementDtos.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class UserManagementServiceTest {
    final UUID actorId = UUID.randomUUID();
    final UUID targetId = UUID.randomUUID();
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final TransactionTemplate transactions = mock(TransactionTemplate.class);
    final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    final UserManagementService service = new UserManagementService(jdbc, encoder, transactions);
    final DatabaseUserDetails adminPrincipal = new DatabaseUserDetails(actorId, "admin", "hash", "ADMIN", true, 0L);
    final UsernamePasswordAuthenticationToken admin = new UsernamePasswordAuthenticationToken(adminPrincipal, null, adminPrincipal.getAuthorities());
    final ManagedUser target = new ManagedUser(targetId, "operator", "ENGINEER", true, 3, Instant.EPOCH, Instant.EPOCH);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        when(transactions.execute(any(TransactionCallback.class))).thenAnswer(invocation ->
                ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(mock(TransactionStatus.class)));
        when(jdbc.query(contains("WHERE id=? AND username=? AND role='ADMIN'"), any(ResultSetExtractor.class), any(Object[].class))).thenReturn(actorId);
        when(jdbc.query(contains("FROM app_users WHERE id=?"), any(RowMapper.class), any(Object[].class))).thenReturn(List.of(target));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    }

    @Test
    void creatingUserStoresBcryptAndReturnsOnlyPublicFields() {
        ManagedUser created = service.create(new UserCreate("operator", "維修好", "OPERATOR"), admin);
        ArgumentCaptor<Object[]> values = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(startsWith("INSERT INTO app_users"), values.capture());
        assertThat(encoder.matches("維修好", values.getValue()[2].toString())).isTrue();
        assertThat(new ObjectMapper().writeValueAsString(created)).doesNotContain("password", "hash", "維修好");
        verify(jdbc).update(contains("INSERT INTO user_account_events"), any(Object[].class));
    }

    @Test
    void duplicateNameReturnsConflictWithoutReplacingExistingUser() {
        when(jdbc.update(startsWith("INSERT INTO app_users"), any(Object[].class))).thenThrow(new DuplicateKeyException("duplicate"));
        assertThatThrownBy(() -> service.create(new UserCreate("operator", "1234", "ENGINEER"), admin))
                .isInstanceOf(ApiException.class).hasMessageContaining("已存在");
        verify(jdbc, never()).update(startsWith("UPDATE app_users"), any(Object[].class));
    }

    @Test
    void staleVersionRejectsChangeBeforeWriting() {
        assertThatThrownBy(() -> service.update(targetId, new UserUpdate(2L, "OPERATOR", true), admin))
                .isInstanceOf(ApiException.class).hasMessageContaining("重新載入");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void currentAdminCannotDisableOrDemoteSelf() {
        ManagedUser self = new ManagedUser(actorId, "admin", "ADMIN", true, 0, Instant.EPOCH, Instant.EPOCH);
        when(jdbc.query(contains("FROM app_users WHERE id=?"), any(RowMapper.class), any(Object[].class))).thenReturn(List.of(self));
        for (UserUpdate change : List.of(new UserUpdate(0L, "OPERATOR", true), new UserUpdate(0L, "ADMIN", false))) {
            assertThatThrownBy(() -> service.update(actorId, change, admin)).isInstanceOf(ApiException.class).hasMessageContaining("不能");
        }
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void lastEnabledAdminAndConcurrentUpdateAreProtected() {
        ManagedUser last = new ManagedUser(targetId, "other-admin", "ADMIN", true, 3, Instant.EPOCH, Instant.EPOCH);
        when(jdbc.query(contains("FROM app_users WHERE id=?"), any(RowMapper.class), any(Object[].class))).thenReturn(List.of(last));
        when(jdbc.queryForObject(contains("enabled=true AND role='ADMIN'"), eq(Integer.class))).thenReturn(1);
        assertThatThrownBy(() -> service.update(targetId, new UserUpdate(3L, "OPERATOR", true), admin))
                .isInstanceOf(ApiException.class).hasMessageContaining("至少");
        verify(jdbc).query(contains("pg_advisory_xact_lock"), any(ResultSetExtractor.class));
    }

    @Test
    void roleChangeAndPasswordResetBumpVersionAndAuditWithoutPlaintext() {
        service.update(targetId, new UserUpdate(3L, "OPERATOR", false), admin);
        verify(jdbc).update(contains("SET role=?,enabled=?,auth_version=auth_version+1"), eq("OPERATOR"), eq(false), eq(targetId), eq(3L));
        service.resetPassword(targetId, new PasswordReset(3L, "😀 中"), admin);
        ArgumentCaptor<Object[]> values = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("SET password_hash=?,auth_version=auth_version+1"), values.capture());
        assertThat(encoder.matches("😀 中", values.getValue()[0].toString())).isTrue();
        verify(jdbc, times(2)).update(contains("INSERT INTO user_account_events"), any(Object[].class));
    }

    @Test
    void resetOwnPasswordUsesSeparateVerifiedCurrentPasswordFlow() {
        assertThatThrownBy(() -> service.resetPassword(actorId, new PasswordReset(0L, "1234"), admin))
                .isInstanceOf(ApiException.class).hasMessageContaining("更改密碼");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void invalidRoleAndLegacyViewerRequestsNeverReachDatabase() {
        clearInvocations(jdbc);
        var viewer = new UsernamePasswordAuthenticationToken("viewer", null, List.of(new SimpleGrantedAuthority("ROLE_VIEWER")));
        assertThatThrownBy(() -> service.list(0, 20, null, viewer)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.create(new UserCreate("x", "1234", "SUPER_ADMIN"), admin)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.create(new UserCreate("x", "1234", "VIEWER"), admin))
                .isInstanceOf(ApiException.class).hasMessageContaining("OPERATOR");
        verifyNoInteractions(jdbc);
    }
    @Test
    void permanentDeletionArchivesHistoryAndRejectsWrongConfirmation() {
        assertThatThrownBy(() -> service.delete(targetId, new UserDelete(3L, "wrong"), admin))
                .isInstanceOf(ApiException.class).hasMessageContaining("不一致");
        verify(jdbc, never()).update(startsWith("DELETE FROM app_users"), any(Object[].class));
        service.delete(targetId, new UserDelete(3L, "operator"), admin);
        verify(jdbc).update(startsWith("INSERT INTO deleted_user_accounts"), any(Object[].class));
        verify(jdbc, times(7)).update(startsWith("INSERT INTO deleted_user_references"), any(Object[].class));
        verify(jdbc).update(startsWith("DELETE FROM app_users"), eq(targetId), eq(3L));
    }

    @Test
    void permanentDeletionRejectsSelfLastAdministratorAndViewer() {
        ManagedUser self = new ManagedUser(actorId, "admin", "ADMIN", true, 0, Instant.EPOCH, Instant.EPOCH);
        when(jdbc.query(contains("FROM app_users WHERE id=?"), any(RowMapper.class), any(Object[].class))).thenReturn(List.of(self));
        assertThatThrownBy(() -> service.delete(actorId, new UserDelete(0L, "admin"), admin))
                .isInstanceOf(ApiException.class).hasMessageContaining("不能");
        ManagedUser last = new ManagedUser(targetId, "last", "ADMIN", true, 3, Instant.EPOCH, Instant.EPOCH);
        when(jdbc.query(contains("FROM app_users WHERE id=?"), any(RowMapper.class), any(Object[].class))).thenReturn(List.of(last));
        when(jdbc.queryForObject(contains("enabled=true AND role='ADMIN'"), eq(Integer.class))).thenReturn(1);
        assertThatThrownBy(() -> service.delete(targetId, new UserDelete(3L, "last"), admin))
                .isInstanceOf(ApiException.class).hasMessageContaining("至少");
        var operator = new UsernamePasswordAuthenticationToken("operator", null, List.of(new SimpleGrantedAuthority("ROLE_OPERATOR")));
        assertThatThrownBy(() -> service.delete(targetId, new UserDelete(3L, "last"), operator)).isInstanceOf(ApiException.class);
        verify(jdbc, never()).update(startsWith("DELETE FROM app_users"), any(Object[].class));
    }

}
