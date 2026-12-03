package com.smartlineops.maintenance;

import java.util.UUID;
import java.util.Set;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;
import com.smartlineops.mcp.McpProtocolClient;
import com.smartlineops.mcp.McpUserScopeRegistry;

/** 對話與工作台共用同一條可重試、具冪等性的維修確認流程。 */
@Service
@RequiredArgsConstructor
public class MaintenanceConfirmationService {
    private final MaintenanceService maintenanceService;
    private final McpProtocolClient mcpProtocolClient;
    private final McpUserScopeRegistry mcpUserScopeRegistry;

    public ApiDtos.MaintenanceRecordResponse confirm(UUID draftId, Integer version, boolean confirmStart, Authentication authentication) {
        ApiDtos.MaintenanceDraftResponse current = maintenanceService.getDraft(draftId, authentication);
        if ("CONFIRMED".equals(current.state()) || current.recordId() != null) {
            ApiDtos.MaintenanceConfirmationResponse status = maintenanceService.confirmationStatus(draftId, authentication);
            if (status.record() != null && "CONFIRMED".equals(current.state())) {
                completeIncidentStatus(status.record(), authentication);
                return status.record();
            }
        }
        Object incidentValue = current.payload().get("incidentId");
        UUID incidentId = incidentValue == null ? null : UUID.fromString(incidentValue.toString());
        if (incidentId == null) throw ApiException.invalid("請先將草稿綁定維修事件。");
        ApiDtos.IncidentResponse incident = maintenanceService.getIncident(incidentId);
        if ("CLOSED".equals(incident.status())) throw ApiException.conflict("已結案事件不可新增報告；若故障復發，請建立新事件。");
        if (current.recordId() == null && Set.of("OPEN", "DIAGNOSING", "RESOLVED").contains(incident.status())) {
            if (!confirmStart) throw ApiException.conflict("請先在工作台明確開始本次維修，或確認此聊天草稿是已完成的補記。");
            maintenanceService.advanceIncident(incidentId, "IN_REPAIR", authentication);
        }
        String token = maintenanceService.prepareDraftConfirmation(draftId, version, authentication);
        if (token == null) return maintenanceService.confirmedDraftRecord(draftId, authentication);
        String scope = mcpUserScopeRegistry.issue(authentication);
        var arguments = java.util.Map.<String, Object>of("draftId", draftId.toString(), "version", version, "confirmationToken", token);
        McpProtocolClient.ToolCallResult recordResult = mcpProtocolClient.call(scope, "create_maintenance_record", arguments);
        if (recordResult.isError()) throw ApiException.unavailable("維修紀錄確認未完成；請重試同一草稿以查回或完成原紀錄。");
        McpProtocolClient.ToolCallResult feedbackResult = mcpProtocolClient.call(scope, "create_diagnosis_feedback", arguments);
        if (feedbackResult.isError()) throw ApiException.unavailable("維修紀錄已建立；回饋尚未完成，請重試同一草稿確認。");
        ApiDtos.MaintenanceRecordResponse record = maintenanceService.confirmedDraftRecord(draftId, authentication);
        completeIncidentStatus(record, authentication);
        return record;
    }

    private void completeIncidentStatus(ApiDtos.MaintenanceRecordResponse record, Authentication authentication) {
        if (!"RESOLVED".equals(record.result()) || !record.id().equals(maintenanceService.latestRecordId(record.incidentId()))) return;
        ApiDtos.IncidentResponse latest = maintenanceService.getIncident(record.incidentId());
        if ("IN_REPAIR".equals(latest.status())) maintenanceService.advanceIncident(record.incidentId(), "RESOLVED", authentication);
    }
}
