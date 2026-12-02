package com.smartlineops.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class InitialAdminCliTest {
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement lock = mock(PreparedStatement.class);
    private final PreparedStatement count = mock(PreparedStatement.class);
    private final PreparedStatement insert = mock(PreparedStatement.class);
    private final PreparedStatement audit = mock(PreparedStatement.class);

    private void database(long users) throws SQLException {
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.prepareStatement(contains("pg_advisory_xact_lock"))).thenReturn(lock);
        when(connection.prepareStatement("SELECT count(*) FROM app_users")).thenReturn(count);
        when(connection.prepareStatement(contains("INSERT INTO app_users"))).thenReturn(insert);
        when(connection.prepareStatement(contains("INSERT INTO user_account_events"))).thenReturn(audit);
        ResultSet rows = mock(ResultSet.class);
        when(count.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getLong(1)).thenReturn(users);
        when(insert.executeUpdate()).thenReturn(1);
        when(audit.executeUpdate()).thenReturn(1);
    }

    @Test
    void emptyDatabaseCreatesBcryptAdminAndAuditInOneLockedTransaction() throws Exception {
        database(0);
        var encoder = new BCryptPasswordEncoder();

        var id = InitialAdminCli.createInitialAdmin(connection, "first.admin", "中😀! ", encoder);

        verify(lock).setString(1, "smartlineops.user-management");
        verify(insert).setObject(1, id);
        verify(insert).setString(2, "first.admin");
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(insert).setString(eq(3), hash.capture());
        assertThat(hash.getValue()).isNotEqualTo("中😀! ");
        assertThat(encoder.matches("中😀! ", hash.getValue())).isTrue();
        verify(audit).setObject(2, id);
        verify(connection).commit();
        verify(connection, never()).rollback();
        verify(connection).setAutoCommit(true);
    }

    @Test
    void existingAccountsAreNeverOverwritten() throws Exception {
        database(1);

        assertThatThrownBy(() -> InitialAdminCli.createInitialAdmin(connection, "admin", "abcd", new BCryptPasswordEncoder()))
                .isInstanceOf(InitialAdminCli.AlreadyInitializedException.class);

        verify(connection).rollback();
        verify(connection, never()).commit();
        verifyNoInteractions(insert, audit);
    }

    @Test
    void auditFailureRollsBackTheNewAccount() throws Exception {
        database(0);
        when(audit.executeUpdate()).thenThrow(new SQLException("資料庫錯誤"));

        assertThatThrownBy(() -> InitialAdminCli.createInitialAdmin(connection, "admin", "abcd", new BCryptPasswordEncoder()))
                .isInstanceOf(SQLException.class);

        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    @Test
    void invalidInputIsRejectedBeforeOpeningDatabase() {
        var opener = mock(InitialAdminCli.ConnectionOpener.class);
        var output = new ByteArrayOutputStream();
        var error = new ByteArrayOutputStream();
        String encoded = Base64.getEncoder().encodeToString("12345".getBytes(StandardCharsets.UTF_8));

        int status = InitialAdminCli.execute(new BufferedReader(new StringReader("admin\n" + encoded + "\n")),
                new PrintStream(output), new PrintStream(error), opener);

        assertThat(status).isEqualTo(1);
        assertThat(output.toString(StandardCharsets.UTF_8)).isEmpty();
        assertThat(error.toString(StandardCharsets.UTF_8)).contains("1–4 個字元").doesNotContain("12345", encoded);
        verifyNoInteractions(opener);
    }

    @Test
    void connectionErrorsDoNotExposeCredentials() throws Exception {
        var opener = mock(InitialAdminCli.ConnectionOpener.class);
        when(opener.open()).thenThrow(new SQLException("jdbc:postgresql://private secret=password"));
        var output = new ByteArrayOutputStream();
        var error = new ByteArrayOutputStream();
        String encoded = Base64.getEncoder().encodeToString("abcd".getBytes(StandardCharsets.UTF_8));

        int status = InitialAdminCli.execute(new BufferedReader(new StringReader("admin\n" + encoded + "\n")),
                new PrintStream(output), new PrintStream(error), opener);

        assertThat(status).isEqualTo(1);
        assertThat(error.toString(StandardCharsets.UTF_8)).contains("請確認資料庫連線及 migration")
                .doesNotContain("jdbc:", "private", "secret", "password", "abcd", encoded);
    }
}
