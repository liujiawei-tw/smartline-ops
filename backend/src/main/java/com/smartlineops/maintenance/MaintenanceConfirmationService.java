package com.smartlineops.maintenance;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.mcp.McpProtocolClient;
import com.smartlineops.mcp.McpUserScopeRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/** Shared confirmation path for saving a repair result and, when evidence permits, completing delivery. */
@Service
@RequiredArgsConstructor
public class MaintenanceConfirmationService {
    private final MaintenanceService maintenanceService;
    private final MaintenanceWorkflowService workflowService;
    private final McpProtocolClient mcpProtocolClient;
    private final McpUserScopeRegistry mcpUserScopeRegistry;

    /** Backward-compatible request: save a report, never close an incident. */
    public ApiDtos.MaintenanceRecordResponse confirm(UUID draftId, Integer version, boolean confirmStart,
            Authentication authentication) {
        ConfirmRequest request = new ConfirmRequest(version, "SAVE_REPORT", legacyRequestId(draftId), null,
                Boolean.TRUE, null, confirmStart);
        return confirm(draftId, request, authentication);
    }

    public ApiDtos.MaintenanceRecordResponse confirm(UUID draftId, ConfirmRequest request, Authentication authentication) {
        if (request == null || request.version() == null) throw ApiException.invalid("草稿版本必填，請重新載入目前的維修成果。");
        String intent = request.intent() == null ? "SAVE_REPORT" : request.intent();
        UUID clientRequestId = request.clientRequestId() == null ? legacyRequestId(draftId) : request.clientRequestId();
        boolean finalAcknowledged = Boolean.TRUE.equals(request.finalReportAcknowledged())
                || request.finalReportAcknowledged() == null && request.confirmStart() != null;
        if (!finalAcknowledged) throw ApiException.invalid("請先核對畫面上完整的維修內容、結果及原因，再一次確認儲存。");

        ApiDtos.MaintenanceDraftResponse current = maintenanceService.getDraft(draftId, authentication);
        Object incidentValue = current.payload().get("incidentId");
        UUID incidentId = incidentValue == null ? null : UUID.fromString(incidentValue.toString());
        if (incidentId == null) throw ApiException.invalid("此維修成果尚未關聯事件，請從事件工作台重新開啟。");
        String result = current.payload().get("result") == null ? null : current.payload().get("result").toString();
        boolean legacySave = "SAVE_REPORT".equals(intent);
        boolean saveAttempt = "SAVE_ATTEMPT".equals(intent);
        boolean saveRepair = "SAVE_REPAIR".equals(intent);
        boolean completeDelivery = "COMPLETE_DELIVERY".equals(intent) || "SAVE_AND_COMPLETE".equals(intent);
        if (!legacySave && !saveAttempt && !saveRepair && !completeDelivery) throw ApiException.invalid("不支援此維修確認方式。");
        if (saveAttempt && !("UNKNOWN".equals(result) || "PARTIAL".equals(result) || "FAILED".equals(result))) {
            throw ApiException.invalid("待確認、部分完成或未排除的結果，請選擇保存本次處理紀錄。");
        }
        if ((saveRepair || completeDelivery) && !"RESOLVED".equals(result)) {
            throw ApiException.invalid("只有已排除問題的維修成果，才能進入設備交付確認。");
        }
        if (completeDelivery
                && (request.deliveryConfirmation() == null || !Boolean.TRUE.equals(request.deliveryConfirmation().confirmed()))) {
            throw ApiException.invalid("請明確確認最新設備交付狀態，或選擇先儲存維修成果。");
        }

        if (current.recordId() != null || "CONFIRMED".equals(current.state())) {
            ApiDtos.MaintenanceConfirmationResponse status = maintenanceService.confirmationStatus(draftId, authentication);
            if (status.record() == null) throw ApiException.conflict("維修紀錄狀態尚未同步，請重新讀取確認結果。");
            // MR 已持久化後只續作剩餘步驟，不再更新已確認內容或重新建立 MR。
            if (!"CONFIRMED".equals(current.state())) {
                String token = maintenanceService.prepareDraftConfirmation(draftId, current.version(), authentication);
                if (token != null) {
                    String scope = mcpUserScopeRegistry.issue(authentication);
                    var args = Map.<String, Object>of("draftId", draftId.toString(), "version", current.version(), "confirmationToken", token);
                    if (mcpProtocolClient.call(scope, "create_diagnosis_feedback", args).isError())
                        throw ApiException.unavailable("正式紀錄已保留，回饋尚未同步；請重試完成提交。");
                }
            } else if (!status.feedbackComplete()) {
                maintenanceService.recoverConfirmedFeedback(draftId, authentication);
            }
            completeIncidentStatus(status.record(), authentication);
            // 續作不沿用舊設備核對結果；重新顯示最新交付狀態，另行確認結案。
            return status.record();
        }

        // 舊草稿不可在正式確認時悄悄改寫已核對的內容。
        if (!ReportCause.matches(current.payload())) throw ApiException.conflict("原因已改為由實際維修內容帶入，請重新開啟維修成果核對並保存草稿。");
        // 首次確認必須對應使用者實際核對的草稿版本；不得用新的伺服器版本替代。
        if (!request.version().equals(current.version())) throw ApiException.conflict("草稿已被更新，請重新核對完整維修成果後再確認。");
        ApiDtos.IncidentResponse incident = maintenanceService.getIncident(incidentId);
        if (request.incidentVersion() != null && request.incidentVersion() != incident.version()) {
            throw ApiException.conflict("事件已更新，請重新核對設備及工作內容後再儲存。");
        }
        if ("CLOSED".equals(incident.status())) throw ApiException.conflict("已結案事件為唯讀；若故障復發，請建立新事件。");
        if ("RESOLVED".equals(incident.status())) throw ApiException.conflict("此事件已有已排除的維修成果；若需再次處理，請明確選擇「繼續維修」。");

        if (completeDelivery && request.incidentVersion() == null) throw ApiException.invalid("交付前須核對案件版本。");
        if (workflowService.workflow(incidentId, authentication).blockers().stream()
                .anyMatch(blocker -> "CONTROL_PENDING".equals(blocker.code())))
            throw ApiException.conflict("設備控制仍待確認，請先回工作台核對設備回覆。");
        maintenanceService.assertReportSourcesReviewed(incidentId, current.payload());
        int reviewedIncidentVersion = incident.version();

        // One visible final acknowledgement marks both conservative defaults; users do not re-click each field.
        ApiDtos.MaintenanceDraftResponse acknowledged = maintenanceService.patchDraft(draftId, request.version(), Map.of(),
                Map.of("resultAcknowledged", true, "causeAcknowledged", true), authentication);
        if ("OPEN".equals(incident.status()) || "DIAGNOSING".equals(incident.status())) {
            reviewedIncidentVersion = workflowService.accept(incidentId,
                    new MaintenanceWorkflowService.AcceptRequest(incident.version(), clientRequestId), authentication).incident().version();
        }

        String token = maintenanceService.prepareDraftConfirmation(draftId, acknowledged.version(), reviewedIncidentVersion, authentication);
        if (token == null) return maintenanceService.confirmedDraftRecord(draftId, authentication);
        String scope = mcpUserScopeRegistry.issue(authentication);
        var arguments = Map.<String, Object>of("draftId", draftId.toString(), "version", acknowledged.version(), "confirmationToken", token);
        McpProtocolClient.ToolCallResult recordResult = mcpProtocolClient.call(scope, "create_maintenance_record", arguments);
        if (recordResult.isError()) {
            var status = maintenanceService.confirmationStatus(draftId, authentication);
            if (status.record() == null) {
                maintenanceService.assertReportSourcesReviewed(incidentId, acknowledged.payload());
                if (maintenanceService.getIncident(incidentId).version() != reviewedIncidentVersion)
                    throw ApiException.conflict("案件已更新，請重新核對維修成果。");
            }
            throw ApiException.unavailable("維修紀錄尚未完成；請用相同確認編號重讀或續作原紀錄。");
        }
        McpProtocolClient.ToolCallResult feedbackResult = mcpProtocolClient.call(scope, "create_diagnosis_feedback", arguments);
        if (feedbackResult.isError()) throw ApiException.unavailable("維修紀錄已建立，附帶回饋仍待同步；請重試同一筆確認。");
        ApiDtos.MaintenanceRecordResponse record = maintenanceService.confirmedDraftRecord(draftId, authentication);
        if (completeDelivery) {
            Integer afterRecordVersion = maintenanceService.incidentVersionAfterRecord(incidentId, record.id());
            ApiDtos.IncidentResponse resolved = maintenanceService.resolveAfterConfirmedRecord(incidentId, record.id(), afterRecordVersion, authentication);
            if (!"RESOLVED".equals(resolved.status()) || maintenanceService.hasDeferredResolution(record)) return record;
            workflowService.completeDelivery(incidentId, new MaintenanceWorkflowService.DeliveryRequest(record.id(), resolved.version(),
                    clientRequestId, new MaintenanceWorkflowService.DeliveryConfirmation(true)), authentication);
        } else completeIncidentStatus(record, authentication);
        return record;
    }

    private void completeIncidentStatus(ApiDtos.MaintenanceRecordResponse record, Authentication authentication) {
        if (!"RESOLVED".equals(record.result()) || !record.id().equals(maintenanceService.latestRecordId(record.incidentId()))
                || maintenanceService.hasCompletedRecordDisposition(record)) return;
        ApiDtos.IncidentResponse latest = maintenanceService.getIncident(record.incidentId());
        if ("IN_REPAIR".equals(latest.status())) maintenanceService.resolveAfterConfirmedRecord(record.incidentId(), record.id(), authentication);
    }

    private UUID legacyRequestId(UUID draftId) {
        return UUID.nameUUIDFromBytes(("legacy-confirm:" + draftId).getBytes(StandardCharsets.UTF_8));
    }

    public record ConfirmRequest(Integer version, String intent, UUID clientRequestId, Integer incidentVersion,
                                 Boolean finalReportAcknowledged, DeliveryConfirmation deliveryConfirmation,
                                 Boolean confirmStart) { }
    public record DeliveryConfirmation(Boolean confirmed) { }
}
