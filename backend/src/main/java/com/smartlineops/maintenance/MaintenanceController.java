package com.smartlineops.maintenance;

import java.util.Map;
import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class MaintenanceController {

    private final MaintenanceService maintenanceService;
    private final WorkspaceReportService workspaceReportService;
    private final MaintenanceConfirmationService confirmationService;

    @PostMapping("/api/incidents")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.IncidentResponse> createIncident(@Valid @RequestBody MaintenanceService.IncidentCreate request,
                                                                  Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(maintenanceService.createIncident(request, authentication));
    }

    @GetMapping("/api/incidents")
    public ApiDtos.PageResponse<?> incidents(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String equipmentCode, @RequestParam(required = false) String statusGroup,
            @RequestParam(required = false) String q, @RequestParam(required = false) String sort,
            @RequestParam(required = false) Boolean mine, Authentication authentication) {
        if (Boolean.TRUE.equals(mine) || statusGroup != null || q != null || sort != null) {
            UUID mineActor = Boolean.TRUE.equals(mine) ? maintenanceService.authenticatedUserId(authentication) : null;
            return maintenanceService.searchIncidents(page, size, equipmentCode, statusGroup, q, mineActor);
        }
        return maintenanceService.listIncidents(page, size, equipmentCode);
    }

    @GetMapping("/api/incidents/summary-counts")
    public ApiDtos.IncidentSummaryCounts incidentSummaryCounts(@RequestParam(required = false) Boolean mine,
            Authentication authentication) {
        return maintenanceService.incidentSummaryCounts(Boolean.TRUE.equals(mine)
                ? maintenanceService.authenticatedUserId(authentication) : null);
    }

    @GetMapping("/api/maintenance/resolve")
    public ApiDtos.MaintenanceResolveResponse resolveMaintenance(@RequestParam(required = false) String incident,
                                                                  @RequestParam(required = false) String record) {
        return maintenanceService.resolveMaintenance(incident, record);
    }

    @GetMapping("/api/incidents/{id}")
    public ApiDtos.IncidentResponse incident(@PathVariable UUID id) { return maintenanceService.getIncident(id); }

    @GetMapping("/api/incidents/{id}/activities")
    public ApiDtos.PageResponse<ApiDtos.MaintenanceActivityResponse> activities(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size,
            @RequestParam(defaultValue = "asc") String order, Authentication authentication) {
        return maintenanceService.listActivities(id, page, size, order, authentication);
    }

    @GetMapping("/api/incidents/{id}/report-origin")
    public ResponseEntity<ApiDtos.MaintenanceActivityResponse> reportOrigin(@PathVariable UUID id) {
        var origin = maintenanceService.reportOrigin(id);
        return origin == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(origin);
    }

    @GetMapping("/api/incidents/{id}/alarms")
    public java.util.List<ApiDtos.AlarmResponse> incidentAlarms(@PathVariable UUID id) { return maintenanceService.incidentAlarms(id); }

    @PostMapping("/api/incidents/{id}/activities")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.MaintenanceActivityResponse> createActivity(@PathVariable UUID id,
            @RequestBody MaintenanceService.ActivityCreate request, Authentication authentication) {
        MaintenanceService.ActivitySave result = maintenanceService.createActivity(id, request, authentication);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.activity());
    }

    @GetMapping("/api/incidents/{id}/unavailable-owner-submission")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.MaintenanceRecordResponse> unavailableOwnerSubmission(@PathVariable UUID id, Authentication authentication) {
        var record=maintenanceService.unavailableOwnerSubmission(id,authentication);
        return record==null?ResponseEntity.noContent().build():ResponseEntity.ok(record);
    }

    @PostMapping("/api/incidents/{id}/unavailable-owner-submission/{recordId}")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.MaintenanceRecordResponse recoverUnavailableOwnerSubmission(@PathVariable UUID id,@PathVariable UUID recordId,Authentication authentication) {
        return maintenanceService.recoverUnavailableOwnerSubmission(id,recordId,authentication);
    }

    @GetMapping("/api/incidents/{id}/workspace-draft")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.MaintenanceDraftResponse> workspaceDraft(@PathVariable UUID id, Authentication authentication) {
        var draft = maintenanceService.workspaceDraft(id, authentication);
        return draft == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(draft);
    }

    @PostMapping("/api/incidents/{id}/workspace-draft")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.MaintenanceDraftResponse> createWorkspaceDraft(@PathVariable UUID id, Authentication authentication) {
        ApiDtos.MaintenanceDraftResponse draft = maintenanceService.createWorkspaceDraft(id, authentication);
        return draft == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(draft);
    }

    @GetMapping("/api/incidents/{id}/workspace-report-sources")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public java.util.List<ApiDtos.MaintenanceActivityResponse> reportSources(@PathVariable UUID id) {
        // 只取本輪尚未形成正式紀錄的工作來源，而非整份歷史。
        return maintenanceService.reviewableReportSources(id);
    }

    @PostMapping("/api/incidents/{id}/workspace-report")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public WorkspaceReportService.ComposeResponse composeReport(@PathVariable UUID id,
            @RequestBody WorkspaceReportService.ComposeRequest request) {
        return workspaceReportService.compose(id, request);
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
            @RequestParam(required = false) String result, @RequestParam(required = false) String causeStatus,
            @RequestParam(required = false) String q) {
        return maintenanceService.listRecords(page, size, equipmentCode, incidentId, result, causeStatus, q);
    }

    @GetMapping("/api/maintenance/records/{id}")
    public ApiDtos.MaintenanceRecordResponse record(@PathVariable UUID id) { return maintenanceService.getRecord(id); }

    @GetMapping("/api/maintenance/drafts/{id}")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.MaintenanceDraftResponse draft(@PathVariable UUID id, Authentication authentication) {
        return maintenanceService.getDraft(id, authentication);
    }

    @GetMapping("/api/maintenance/drafts/{id}/confirmation")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.MaintenanceConfirmationResponse confirmation(@PathVariable UUID id, Authentication authentication) {
        return maintenanceService.confirmationStatus(id, authentication);
    }

    @GetMapping("/api/maintenance/drafts/{id}/alternates")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public java.util.List<ApiDtos.MaintenanceDraftAlternateResponse> draftAlternates(@PathVariable UUID id, Authentication authentication) {
        return maintenanceService.draftAlternates(id, authentication);
    }

    @PostMapping("/api/maintenance/drafts/{id}/reconcile")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.MaintenanceDraftResponse reconcileDraft(@PathVariable UUID id, @Valid @RequestBody ReconcileRequest request,
            Authentication authentication) {
        return maintenanceService.reconcileDraft(id, request.version(), request.alternateDraftId(), request.alternateVersion(),
                request.payload(), request.acknowledgements(), authentication);
    }

    @PostMapping("/api/maintenance/drafts/{id}/bind-incident")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.MaintenanceDraftResponse bindDraftIncident(@PathVariable UUID id,
            @Valid @RequestBody BindIncidentRequest request, Authentication authentication) {
        return maintenanceService.bindDraftIncident(id, request.version(), request.incidentId(), authentication);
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
        return maintenanceService.patchDraft(id, request.version(), request.payload(), request.acknowledgements(), authentication);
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
            @Valid @RequestBody MaintenanceConfirmationService.ConfirmRequest request, Authentication authentication) {
        return confirmationService.confirm(id, request, authentication);
    }

    public record DraftPatch(@NotNull @PositiveOrZero Integer version, @NotNull Map<String, Object> payload, Map<String, Boolean> acknowledgements) { }
    public record BindIncidentRequest(@NotNull @PositiveOrZero Integer version, @NotNull UUID incidentId) { }
    public record ReconcileRequest(@NotNull @PositiveOrZero Integer version, @NotNull UUID alternateDraftId, @NotNull @PositiveOrZero Integer alternateVersion,
                                   @NotNull Map<String, Object> payload, Map<String, Boolean> acknowledgements) { }
}
