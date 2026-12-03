package com.smartlineops.auth;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.api.ApiExceptionHandler;
import com.smartlineops.auth.UserManagementDtos.ManagedUser;
import com.smartlineops.config.SmartLineOpsProperties;
import com.smartlineops.mcp.McpUserScopeRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(UserManagementController.class)
@Import({SecurityBoundaryTest.SecurityTestConfiguration.class, SmartLineOpsProperties.class, ApiExceptionHandler.class})
class UserManagementBoundaryTest {
    @Autowired MockMvc mvc;
    @MockitoBean UserManagementService service;
    @MockitoBean McpUserScopeRegistry scopeRegistry;
    @MockitoBean JdbcTemplate jdbc;

    @Test
    void onlyAdminCanListCreateUpdateOrResetPasswords() throws Exception {
        String id = UUID.randomUUID().toString();
        mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
        for (String role : List.of("OPERATOR", "ENGINEER")) {
            mvc.perform(get("/api/admin/users").with(user("other").roles(role))).andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/users").with(user("other").roles(role)).with(csrf())
                    .contentType("application/json").content("{\"username\":\"newuser\",\"password\":\"1234\",\"role\":\"OPERATOR\"}"))
                    .andExpect(status().isForbidden());
            mvc.perform(patch("/api/admin/users/" + id).with(user("other").roles(role)).with(csrf())
                    .contentType("application/json").content("{\"version\":0,\"role\":\"ADMIN\",\"enabled\":true}"))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/users/" + id + "/password").with(user("other").roles(role)).with(csrf())
                    .contentType("application/json").content("{\"version\":0,\"newPassword\":\"1234\"}"))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }

    @Test
    void adminWritesRequireCsrfAndResponsesNeverIncludeCredentials() throws Exception {
        var response = new ManagedUser(UUID.randomUUID(), "newuser", "OPERATOR", true, 0, Instant.EPOCH, Instant.EPOCH);
        when(service.create(any(), any())).thenReturn(response);
        String body = "{\"username\":\"newuser\",\"password\":\"1234\",\"role\":\"OPERATOR\"}";
        mvc.perform(post("/api/admin/users").with(user("admin").roles("ADMIN"))
                .contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/users").with(user("admin").roles("ADMIN")).with(csrf())
                .contentType("application/json").content(body)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("newuser"))
                .andExpect(jsonPath("$.password").doesNotExist()).andExpect(jsonPath("$.passwordHash").doesNotExist());
        when(service.list(eq(0), eq(20), isNull(), any())).thenReturn(new ApiDtos.PageResponse<>(List.of(response), 0, 20, 1, 1));
        mvc.perform(get("/api/admin/users").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].password_hash").doesNotExist());
    }

    @Test
    void viewerIsRejectedAsAnObsoleteAccountRole() throws Exception {
        when(service.create(any(), any())).thenThrow(ApiException.invalid("角色必須為 ADMIN、ENGINEER 或 OPERATOR。"));
        mvc.perform(post("/api/admin/users").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType("application/json")
                        .content("{\"username\":\"legacyviewer\",\"password\":\"1234\",\"role\":\"VIEWER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
}
