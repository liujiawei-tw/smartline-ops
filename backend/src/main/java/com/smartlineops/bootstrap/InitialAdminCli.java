package com.smartlineops.bootstrap;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Base64;
import java.util.UUID;

import com.smartlineops.auth.PasswordPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** 僅供持有主機操作權限的人員，在沒有帳號的資料庫建立第一位管理員。 */
public final class InitialAdminCli {
    private InitialAdminCli() { }

    public static void main(String[] args) {
        int status = execute(new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)),
                System.out, System.err, () -> {
                    String url = requiredEnvironment("SPRING_DATASOURCE_URL");
                    String user = requiredEnvironment("SPRING_DATASOURCE_USERNAME");
                    String password = requiredEnvironment("SPRING_DATASOURCE_PASSWORD");
                    Class.forName("org.postgresql.Driver");
                    return DriverManager.getConnection(url, user, password);
                });
        if (status != 0) System.exit(status);
    }

    static int execute(BufferedReader input, PrintStream output, PrintStream error, ConnectionOpener opener) {
        try {
            String username = input.readLine();
            String encodedPassword = input.readLine();
            if (encodedPassword == null || encodedPassword.length() > 32) throw new IllegalArgumentException();
            String password = new String(Base64.getDecoder().decode(encodedPassword), StandardCharsets.UTF_8);
            validate(username, password);
            try (Connection connection = opener.open()) {
                createInitialAdmin(connection, username, password, new BCryptPasswordEncoder());
            }
            output.println("已建立第一位管理員，請以剛才設定的帳號密碼登入。");
            return 0;
        } catch (AlreadyInitializedException exception) {
            error.println("資料庫已有使用者，首次管理員初始化已拒絕；既有帳號未變更。");
        } catch (IllegalArgumentException exception) {
            error.println("帳號須為 1–80 個英數字、點、底線或連字號，且以英數字開頭；密碼須為 1–4 個字元。");
        } catch (IOException exception) {
            error.println("無法讀取初始化輸入，未完成管理員建立。");
        } catch (Exception exception) {
            // 不輸出 JDBC 連線、SQL 參數或原始例外，避免把主機憑證帶入日誌。
            error.println("首次管理員建立失敗，請確認資料庫連線及 migration 已完成；未覆寫既有帳號。");
        }
        return 1;
    }

    static UUID createInitialAdmin(Connection connection, String username, String password,
                                   PasswordEncoder passwordEncoder) throws SQLException {
        validate(username, password);
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            // 與使用者管理共用交易鎖，兩個初始化程序不能同時建立第一位管理員。
            try (var lock = connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtext(?))")) {
                lock.setString(1, "smartlineops.user-management");
                lock.execute();
            }
            try (var count = connection.prepareStatement("SELECT count(*) FROM app_users"); var rows = count.executeQuery()) {
                if (!rows.next() || rows.getLong(1) != 0) throw new AlreadyInitializedException();
            }
            UUID id = UUID.randomUUID();
            try (var insert = connection.prepareStatement("""
                    INSERT INTO app_users(id,username,password_hash,role,enabled,auth_version,updated_at)
                    VALUES (?,?,?,'ADMIN',true,0,now())
                    """)) {
                insert.setObject(1, id);
                insert.setString(2, username);
                insert.setString(3, passwordEncoder.encode(password));
                if (insert.executeUpdate() != 1) throw new SQLException("管理員建立未完成。");
            }
            try (var audit = connection.prepareStatement("""
                    INSERT INTO user_account_events(id,actor_user_id,target_user_id,action,new_role,new_enabled)
                    VALUES (?,NULL,?,'BOOTSTRAP','ADMIN',true)
                    """)) {
                audit.setObject(1, UUID.randomUUID());
                audit.setObject(2, id);
                if (audit.executeUpdate() != 1) throw new SQLException("管理員初始化紀錄未完成。");
            }
            connection.commit();
            return id;
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private static void validate(String username, String password) {
        if (username == null || !username.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}") || !PasswordPolicy.accepts(password)) {
            throw new IllegalArgumentException();
        }
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException("資料庫連線設定不完整。");
        return value;
    }

    @FunctionalInterface
    interface ConnectionOpener { Connection open() throws Exception; }

    static final class AlreadyInitializedException extends RuntimeException { }
}
