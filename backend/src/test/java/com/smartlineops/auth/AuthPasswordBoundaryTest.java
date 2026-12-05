package com.smartlineops.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.smartlineops.config.SmartLineOpsProperties;
import com.smartlineops.mcp.McpUserScopeRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DisabledException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;

@WebMvcTest(AuthController.class)
@Import({SecurityBoundaryTest.SecurityTestConfiguration.class, SmartLineOpsProperties.class})
class AuthPasswordBoundaryTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private AuthenticationManager authenticationManager;
    @MockitoBean private AppUserDetailsService userDetailsService;
    @MockitoBean private PasswordService passwordService;
    @MockitoBean private McpUserScopeRegistry scopeRegistry;
    @MockitoBean private JdbcTemplate jdbcTemplate;

    @Test
    void disabledAccountLoginReturnsUnauthorizedInsteadOfServerError() throws Exception {
        when(authenticationManager.authenticate(any())).thenThrow(new DisabledException("disabled"));
        mockMvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
                .content("{\"username\":\"disabled-user\",\"password\":\"1234\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void passwordChangeRequiresAuthenticatedSessionAndCsrf() throws Exception {
        String payload = "{\"currentPassword\":\"existing-long-password\",\"newPassword\":\"1234\"}";
        mockMvc.perform(post("/api/auth/password").contentType("application/json").content(payload).with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/password").contentType("application/json").content(payload)
                        .with(user("operator").roles("OPERATOR")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(passwordService);
    }

    @Test
    void anySignedInRoleCanChangeOwnPasswordIncludingWhitespace() throws Exception {
        mockMvc.perform(post("/api/auth/password").contentType("application/json")
                        .content("{\"currentPassword\":\"existing-long-password\",\"newPassword\":\"    \"}")
                        .with(user("operator").roles("OPERATOR")).with(csrf()))
                .andExpect(status().isNoContent());
        verify(passwordService).changePassword(any(), eq("existing-long-password"), eq("    "));
    }
}
