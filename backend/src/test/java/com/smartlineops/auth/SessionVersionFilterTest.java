package com.smartlineops.auth;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import com.smartlineops.mcp.McpUserScopeRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class SessionVersionFilterTest {
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final DatabaseUserDetails user = new DatabaseUserDetails(UUID.randomUUID(), "operator", "hash", "ENGINEER", true, 4);

    @BeforeEach
    void setup() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }
    @AfterEach
    void cleanup() { SecurityContextHolder.clearContext(); }

    @Test
    void changedPasswordRoleOrDisabledUserInvalidatesExistingSession() throws Exception {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(0);
        var request = new MockHttpServletRequest("GET", "/api/lines");
        request.setRequestURI("/api/lines");
        MockHttpSession session = (MockHttpSession) request.getSession();
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        new SessionVersionFilter(jdbc).doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(session.isInvalid()).isTrue();
        assertThat(chain.getRequest()).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void currentVersionContinuesAndNeverReturnsCredentials() throws Exception {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
        var request = new MockHttpServletRequest("GET", "/api/auth/me");
        request.setRequestURI("/api/auth/me");
        var chain = new MockFilterChain();
        new SessionVersionFilter(jdbc).doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isSameAs(request);
        verify(jdbc).queryForObject(contains("auth_version=?"), eq(Integer.class), eq(user.getUserId()), eq("operator"), eq("ENGINEER"), eq(4L));
    }

    @Test
    void mcpScopeAlsoExpiresWhenDatabaseVersionChanges() {
        var registry = new McpUserScopeRegistry(jdbc, new tools.jackson.databind.ObjectMapper());
        String token = registry.issue(SecurityContextHolder.getContext().getAuthentication());
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1, 0);
        assertThat(registry.isValid(token)).isTrue();
        assertThat(registry.isValid(token)).isFalse();
        verify(jdbc, times(2)).queryForObject(contains("auth_version=?"), eq(Integer.class), eq(user.getUserId()), eq("operator"), eq("ENGINEER"), eq(4L));
    }
}
