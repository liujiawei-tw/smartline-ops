package com.smartlineops.maintenance;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import com.smartlineops.api.ApiException;
import com.smartlineops.mcp.McpProtocolClient;
import com.smartlineops.mcp.McpUserScopeRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class WorkspaceControlController {
    private final MaintenanceService maintenance;
    private final McpProtocolClient mcp;
    private final McpUserScopeRegistry scopes;

    /** 工作台明確確認後使用私有 MCP，設備範圍由事件決定，不接受任意前端設備參數。 */
    @PostMapping("/api/incidents/{id}/restore-operation")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public Map<String,Object> restore(@PathVariable UUID id, Authentication authentication) {
        var incident = maintenance.getIncident(id);
        if ("CLOSED".equals(incident.status())) throw ApiException.conflict("已結案事件不可操作恢復運轉。");
        String scope = scopes.issue(authentication);
        Map<String,Object> arguments = new LinkedHashMap<>();
        arguments.put("equipmentCode", incident.equipmentCode());
        String grant = scopes.issueWriteGrant(scope, authentication, "restore_equipment_operation", arguments);
        arguments.put("userScope", scope);
        arguments.put("writeGrant", grant);
        var result = mcp.call(scope, "restore_equipment_operation", arguments);
        if (result.isError()) throw ApiException.conflict("恢復運轉未完成，請重新確認作用中警報及設備狀態。");
        return Map.of("accepted", true, "tool", "restore_equipment_operation", "data", result.data());
    }
}
