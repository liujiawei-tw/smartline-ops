package com.smartlineops.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.smartlineops.api.ApiException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class PasswordServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final PasswordService service = new PasswordService(jdbc, encoder);
    private final UUID userId = UUID.randomUUID();
    private final DatabaseUserDetails principal = new DatabaseUserDetails(userId, "engineer", "hash", "ENGINEER", true, 7L);
    private final UsernamePasswordAuthenticationToken user = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());

    @Test
    void acceptsOneToFourUnicodeCharactersWithoutCompositionRestrictions() {
        for (String value : List.of("a", "1234", "維修完成", "!? $", "    ", "😀😀😀😀")) {
            assertThat(PasswordPolicy.accepts(value)).isTrue();
            assertThat(encoder.matches(value, encoder.encode(value))).isTrue();
        }
        for (String value : List.of("", "12345", "😀😀😀😀😀")) assertThat(PasswordPolicy.accepts(value)).isFalse();
        assertThat(PasswordPolicy.accepts(null)).isFalse();
    }

    @Test
    void verifiesExistingLongPasswordThenStoresOnlyBcryptForCurrentUser() {
        String oldPassword = "existing-long-password";
        String originalHash = encoder.encode(oldPassword);
        when(jdbc.query(anyString(), any(ResultSetExtractor.class), eq(userId), eq(7L))).thenReturn(originalHash);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        service.changePassword(user, oldPassword, "😀 中");

        ArgumentCaptor<Object[]> values = ArgumentCaptor.forClass(Object[].class);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), values.capture());
        assertThat(sql.getValue()).contains("auth_version=auth_version+1", "INSERT INTO user_account_events", "CHANGE_PASSWORD");
        Object[] update = values.getValue();
        assertThat(encoder.matches("😀 中", update[0].toString())).isTrue();
        assertThat(update[1]).isEqualTo(userId);
        assertThat(update[2]).isEqualTo(7L);
        assertThat(update[3]).isEqualTo(originalHash);
    }

    @Test
    void wrongCurrentPasswordAndOversizedNewPasswordNeverUpdateCredentials() {
        when(jdbc.query(anyString(), any(ResultSetExtractor.class), eq(userId), eq(7L))).thenReturn(encoder.encode("current"));
        assertThatThrownBy(() -> service.changePassword(user, "wrong", "1234"))
                .isInstanceOf(ApiException.class).hasMessageContaining("目前密碼不正確");
        assertThatThrownBy(() -> service.changePassword(user, "current", "12345"))
                .isInstanceOf(ApiException.class).hasMessageContaining("1–4");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void concurrentCredentialChangeReturnsConflict() {
        when(jdbc.query(anyString(), any(ResultSetExtractor.class), eq(userId), eq(7L))).thenReturn(encoder.encode("current"));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        assertThatThrownBy(() -> service.changePassword(user, "current", "1234"))
                .isInstanceOf(ApiException.class).hasMessageContaining("密碼已變更");
    }
}
