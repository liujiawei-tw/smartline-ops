package com.smartlineops.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartlineops.api.ApiException;
import com.smartlineops.auth.DatabaseUserDetails;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import tools.jackson.databind.ObjectMapper;

class McpUserScopeRegistryTest {
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final McpUserScopeRegistry registry = new McpUserScopeRegistry(jdbc, new ObjectMapper());

    UsernamePasswordAuthenticationToken auth(String role) {
        var user = new DatabaseUserDetails(UUID.randomUUID(), "operator", "hash", role, true, 7);
        return new UsernamePasswordAuthenticationToken(user, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    @Test
    void grantIsParameterBoundAndCanOnlyBeConsumedOnce() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
        var authentication = auth("ENGINEER");
        String scope = registry.issue(authentication);
        Map<String,Object> issued = new LinkedHashMap<>();
        issued.put("equipmentCode", "CV-001");
        issued.put("payload", Map.of("result", "RESOLVED", "actionTaken", "清除異物"));
        String grant = registry.issueWriteGrant(scope, authentication, "save_maintenance_draft", issued);

        Map<String,Object> reordered = new LinkedHashMap<>();
        reordered.put("payload", Map.of("actionTaken", "清除異物", "result", "RESOLVED"));
        reordered.put("equipmentCode", "CV-001");
        var consumed = registry.consumeWriteGrant(grant, scope, "save_maintenance_draft", reordered);
        assertThat(consumed.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_ENGINEER");
        assertThat(consumed.getPrincipal()).isInstanceOf(DatabaseUserDetails.class);
        var principal = (DatabaseUserDetails) consumed.getPrincipal();
        assertThat(principal.getUserId()).isEqualTo(((DatabaseUserDetails) authentication.getPrincipal()).getUserId());
        assertThat(principal.getAuthVersion()).isEqualTo(7L);
        assertThatThrownBy(() -> registry.consumeWriteGrant(grant, scope, "save_maintenance_draft", issued))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void changedArgumentsAndOperatorRoleCannotUseWriteGrant() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
        var authentication = auth("ENGINEER");
        String scope = registry.issue(authentication);
        Map<String,Object> issued = Map.of("equipmentCode", "CV-001");
        String grant = registry.issueWriteGrant(scope, authentication, "create_maintenance_incident", issued);
        assertThatThrownBy(() -> registry.consumeWriteGrant(grant, scope, "create_maintenance_incident",
                Map.of("equipmentCode", "CV-002"))).isInstanceOf(ApiException.class);

        var operator = auth("OPERATOR");
        String operatorScope = registry.issue(operator);
        assertThatThrownBy(() -> registry.issueWriteGrant(operatorScope, operator, "create_maintenance_incident", issued))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void unknownRoleScopeFallsBackToOperatorAndCannotWrite() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
        var unknown = auth("FUTURE_ROLE");
        String scope = registry.issue(unknown);
        assertThat(registry.isValid(scope)).isTrue();
        assertThatThrownBy(() -> registry.issueWriteGrant(scope, unknown, "create_maintenance_incident", Map.of()))
                .isInstanceOf(ApiException.class);
    }
}
