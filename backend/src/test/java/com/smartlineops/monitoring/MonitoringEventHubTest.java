package com.smartlineops.monitoring;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.UUID;
import com.smartlineops.api.ApiException;
import com.smartlineops.auth.DatabaseUserDetails;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

class MonitoringEventHubTest {
    @Test
    void existingStreamIsRemovedBeforeSendingAfterCredentialRevocation() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1, 0);
        MonitoringEventHub hub = new MonitoringEventHub(jdbc);
        var principal = new DatabaseUserDetails(UUID.randomUUID(), "operator", "hash", "OPERATOR", true, 7);
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, "", principal.getAuthorities());
        hub.subscribe(Map.of("state", "RUNNING"), auth);
        assertThat((Map<?, ?>) ReflectionTestUtils.getField(hub, "clients")).hasSize(1);
        hub.publish("equipment.updated", Map.of("state", "STOPPED"));
        assertThat((Map<?, ?>) ReflectionTestUtils.getField(hub, "clients")).isEmpty();
        verify(jdbc, times(2)).queryForObject(anyString(), eq(Integer.class), eq(principal.getUserId()), eq(7L));
    }

    @Test
    void unauthenticatedStreamsAreRejected() {
        MonitoringEventHub hub = new MonitoringEventHub(mock(JdbcTemplate.class));
        assertThatThrownBy(() -> hub.subscribe(Map.of(), null)).isInstanceOf(ApiException.class);
    }
}
