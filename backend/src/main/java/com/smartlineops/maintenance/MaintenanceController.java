package com.smartlineops.maintenance;

import java.util.Map;
import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.mcp.McpProtocolClient;
import com.smartlineops.mcp.McpUserScopeRegistry;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class MaintenanceController {

    private final MaintenanceService maintenanceService;
    private final WorkspaceReportService workspaceReportService;
    private final McpProtocolClient mcpProtocolClient;
    private final McpUserScopeRegistry mcpUserScopeRegistry;

    @PostMapping("/api/incidents")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.IncidentResponse> createIncident(@Valid @RequestBody MaintenanceService.IncidentCreate request,
                                                                  Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(maintenanceService.createIncident(request, authentication));
    }

    @GetMapping("/api/incidents")
    public ApiDtos.PageResponse<ApiDtos.IncidentResponse> incidents(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String equipmentCode) {
        return maintenanceService.listIncidents(page, size, equipmentCode);
    }

    @GetMapping("/api/incidents/{id}")
    public ApiDtos.IncidentResponse incident(@PathVariable UUID id) { return maintenanceService.getIncident(id); }

    @GetMapping("/api/incidents/{id}/activities")
    public ApiDtos.PageResponse<ApiDtos.MaintenanceActivityResponse> activities(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return maintenanceService.listActivities(id, page, size);
    }

    @PostMapping("/api/incidents/{id}/activities")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.MaintenanceActivityResponse> createActivity(@PathVariable UUID id,
            @RequestBody MaintenanceService.ActivityCreate request, Authentication authentication) {
        MaintenanceService.ActivitySave result = maintenanceService.createActivity(id, request, authentication);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.activity());
    }

    @GetMapping("/api/incidents/{id}/workspace-draft")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.MaintenanceDraftResponse> workspaceDraft(@PathVariable UUID id, Authentication authentication) {
        var draft = maintenanceService.workspaceDraft(id, authentication);
        return draft == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(draft);
    }

    @PostMapping("/api/incidents/{id}/workspace-draft")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.MaintenanceDraftResponse createWorkspaceDraft(@PathVariable UUID id, Authentication authentication) {
        return maintenanceService.createWorkspaceDraft(id, authentication);
    }

    @PostMapping("/api/incidents/{id}/workspace-report")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public Map<String, String> composeReport(@PathVariable UUID id) {
        return workspaceReportService.compose(id);
    }

    @PatchMapping("/api/incidents/{id}")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.IncidentResponse patchIncident(@PathVariable UUID id,
                                                  @Valid @RequestBody MaintenanceService.IncidentPatch request,
                                                  Authentication authentication) {
        return maintenanceService.patchIncident(id, request, authentication);
    }

    @GetMapping("/api/maintenance/records")
    public ApiDtos.PageResponse<ApiDtos.MaintenanceRecordResponse> records(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String equipmentCode, @RequestParam(required = false) UUID incidentId,
            @RequestParam(required = false) String result, @RequestParam(required = false) String causeStatus) {
        return maintenanceService.listRecords(page, size, equipmentCode, incidentId, result, causeStatus);
    }

    @GetMapping("/api/maintenance/records/{id}")
    public ApiDtos.MaintenanceRecordResponse record(@PathVariable UUID id) { return maintenanceService.getRecord(id); }

    @PostMapping("/api/maintenance/records")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.MaintenanceRecordResponse> createRecord(
            @Valid @RequestBody MaintenanceService.RecordCreate request,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(maintenanceService.createRecord(request, idempotencyKey, authentication));
    }

    @PostMapping("/api/diagnosis/feedback")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.FeedbackResponse> feedback(@Valid @RequestBody MaintenanceService.FeedbackCreate request,
                                                             Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(maintenanceService.createFeedback(request, authentication));
    }

    @PatchMapping("/api/maintenance/drafts/{id}")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.MaintenanceDraftResponse patchDraft(@PathVariable UUID id, @Valid @RequestBody DraftPatch request,
                                                       Authentication authentication) {
        return maintenanceService.patchDraft(id, request.version(), request.payload(), authentication);
    }

    @DeleteMapping("/api/maintenance/drafts/{id}")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<Void> deleteDraft(@PathVariable UUID id, Authentication authentication) {
        maintenanceService.deleteDraft(id, authentication);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/maintenance/drafts/{id}/confirm")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.MaintenanceRecordResponse confirmDraft(@PathVariable UUID id,
            @Valid @RequestBody ConfirmDraftRequest request, Authentication authentication) {
        String token = maintenanceService.prepareDraftConfirmation(id, request.version(), authentication);
        if (token == null) return maintenanceService.confirmedDraftRecord(id, authentication);
        String scope = mcpUserScopeRegistry.issue(authentication);
        Map<String, Object> arguments = Map.of("draftId", id.toString(), "version", request.version(), "confirmationToken", token);
        McpProtocolClient.ToolCallResult record = mcpProtocolClient.call(scope, "create_maintenance_record", arguments);
        if (record.isError()) throw ApiException.unavailable("MCP 維修紀錄確認失敗，請重新確認草稿狀態。");
        McpProtocolClient.ToolCallResult feedback = mcpProtocolClient.call(scope, "create_diagnosis_feedback", arguments);
        if (feedback.isError()) throw ApiException.unavailable("維修紀錄已建立；回饋確認尚未完成，請重試同一草稿確認。");
        return maintenanceService.confirmedDraftRecord(id, authentication);
    }

    public record DraftPatch(Integer version, Map<String, Object> payload) { }
    public record ConfirmDraftRequest(Integer version) { }
}
