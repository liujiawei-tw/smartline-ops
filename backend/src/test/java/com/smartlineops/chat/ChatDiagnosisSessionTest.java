package com.smartlineops.chat;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.*;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.auth.DatabaseUserDetails;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

class ChatDiagnosisSessionTest {
    @Test
    @SuppressWarnings("unchecked")
    void sameOccurrenceResumesButRecurrenceStartsNewAndClearedAlarmIsRejected() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID user = UUID.randomUUID(), equipment = UUID.randomUUID();
        UUID first = UUID.randomUUID(), recurrence = UUID.randomUUID();
        Set<UUID> active = new HashSet<>(List.of(first));
        Map<String, UUID> sessions = new HashMap<>();
        when(jdbc.query(anyString(), any(ResultSetExtractor.class), any(Object[].class))).thenAnswer(call -> {
            String sql = call.getArgument(0);
            if (sql.contains("FROM app_users")) return user;
            if (sql.contains("FROM equipment WHERE")) return equipment;
            UUID id = call.getArgument(2);
            return new ApiDtos.ChatSessionResponse(id, "新對話", "CV-001", null, Instant.now(), Instant.now());
        });
        when(jdbc.queryForObject(contains("FROM fault_events"), eq(Integer.class), any(), any()))
                .thenAnswer(call -> active.contains(call.getArgument(2)) ? 1 : 0);
        when(jdbc.query(contains("diagnosis_key=?"), any(RowMapper.class), any(), any()))
                .thenAnswer(call -> {
                    UUID id = sessions.get(call.getArgument(3));
                    return id == null ? List.of() : List.of(id);
                });
        when(jdbc.update(startsWith("INSERT INTO chat_sessions"), any(Object[].class))).thenAnswer(call -> {
            sessions.put(call.getArgument(8), call.getArgument(1));
            return 1;
        });
        ChatService service = new ChatService(jdbc, null, null, null, null, null, null, null);
        var principal = new DatabaseUserDetails(user, "engineer", "hash", "ENGINEER", true, 0L);
        var auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        var request = new ChatService.ChatSessionCreate("CV-001", null, List.of(first));
        UUID original = service.createSession(request, auth).id();
        assertThat(service.createSession(request, auth).id()).isEqualTo(original);
        active.remove(first);
        active.add(recurrence);
        UUID next = service.createSession(new ChatService.ChatSessionCreate("CV-001", null, List.of(recurrence)), auth).id();
        assertThat(next).isNotEqualTo(original);
        assertThatThrownBy(() -> service.createSession(request, auth)).hasMessageContaining("警報已解除");
        assertThat(sessions).hasSize(2);
        // 未屬於該設備的 occurrence 與已解除警報相同，皆不能建立診斷對話。
        assertThatThrownBy(() -> service.createSession(new ChatService.ChatSessionCreate("CV-001", null,
                List.of(UUID.randomUUID())), auth)).hasMessageContaining("不屬於指定設備");
    }
}
