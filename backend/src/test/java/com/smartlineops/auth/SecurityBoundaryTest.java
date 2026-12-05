package com.smartlineops.auth;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.smartlineops.mcp.McpUserScopeRegistry;
import com.smartlineops.config.SmartLineOpsProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(SecurityBoundaryTest.ProbeController.class)
@Import({SecurityBoundaryTest.SecurityTestConfiguration.class, SecurityBoundaryTest.ProbeController.class,
        SmartLineOpsProperties.class})
class SecurityBoundaryTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private McpUserScopeRegistry scopeRegistry;

    @MockitoBean private JdbcTemplate jdbcTemplate;

    @Test
    void operatorsCanReadAndReportButCannotPerformEngineeringWrites() throws Exception {
        mockMvc.perform(get("/api/knowledge/items").with(user("operator").roles("OPERATOR")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/incidents").with(user("operator").roles("OPERATOR")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/maintenance/records").with(user("operator").roles("OPERATOR")))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/maintenance/requests").with(user("operator").roles("OPERATOR")).with(csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/knowledge/items").with(user("operator").roles("OPERATOR")).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/knowledge/items").with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/knowledge/items").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    void engineerCanManageMaintenanceAndSimulate() throws Exception {
        mockMvc.perform(post("/api/maintenance/probe").with(user("engineer").roles("ENGINEER")).with(csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/maintenance/probe").with(user("operator").roles("OPERATOR")).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/simulation/probe").with(user("engineer").roles("ENGINEER")).with(csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/simulation/probe").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    void unauthenticatedApiRequestsReturn401WhileInsufficientRolesRemain403() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/simulation/probe").with(user("operator").roles("OPERATOR")).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @RestController
    static class ProbeController {
        @GetMapping("/api/auth/me")
        String currentUser() { return "ok"; }

        @GetMapping("/api/knowledge/items")
        String readKnowledge() { return "ok"; }

        @GetMapping("/api/incidents")
        String readIncidents() { return "ok"; }

        @GetMapping("/api/maintenance/records")
        String readRecords() { return "ok"; }

        @PostMapping("/api/knowledge/items")
        String writeKnowledge() { return "ok"; }

        @PostMapping("/api/maintenance/probe")
        String maintenance() { return "ok"; }

        @PostMapping("/api/maintenance/requests")
        String requestMaintenance() { return "ok"; }

        @PostMapping("/api/simulation/probe")
        String simulation() { return "ok"; }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @Import({SecurityConfiguration.class, InternalSecretFilter.class})
    static class SecurityTestConfiguration { }
}
