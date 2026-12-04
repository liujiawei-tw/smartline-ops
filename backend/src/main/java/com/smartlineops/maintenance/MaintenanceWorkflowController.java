package com.smartlineops.maintenance;

import java.util.Map;
import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class MaintenanceWorkflowController {
    private final MaintenanceWorkflowService workflow;

    @PostMapping("/api/maintenance/requests")
    @PreAuthorize("hasAnyRole('OPERATOR','ENGINEER','ADMIN')")
    public ResponseEntity<MaintenanceWorkflowService.RequestResponse> request(
            @RequestBody MaintenanceWorkflowService.RequestCreate request, Authentication authentication) {
        MaintenanceWorkflowService.RequestResponse response = workflow.request(request, authentication);
        return ResponseEntity.status(response.pendingReportId() != null && response.incident() == null ? HttpStatus.ACCEPTED : response.created() ? HttpStatus.CREATED : HttpStatus.OK).body(response);
    }

    @GetMapping("/api/maintenance/pending-reports")
    @PreAuthorize("hasAnyRole('OPERATOR','ENGINEER','ADMIN')")
    public java.util.List<MaintenanceWorkflowService.PendingReportView> pendingReports(Authentication authentication) {
        return workflow.pendingReports(authentication);
    }

    @PostMapping("/api/maintenance/pending-reports/{id}/resolve")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public MaintenanceWorkflowService.RequestResponse resolvePending(@PathVariable UUID id,
            @RequestBody MaintenanceWorkflowService.ResolvePendingRequest request, Authentication authentication) {
        return workflow.resolvePendingReport(id, request, authentication);
    }

    @PostMapping("/api/maintenance/requests/accept")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.IncidentWorkflow acceptFromEquipment(@RequestBody MaintenanceWorkflowService.AcceptFromEquipment request,
            Authentication authentication) {
        return workflow.acceptFromEquipment(request, authentication);
    }

    @GetMapping("/api/incidents/{id}/workflow")
    @PreAuthorize("hasAnyRole('OPERATOR','ENGINEER','ADMIN')")
    public ApiDtos.IncidentWorkflow workflow(@PathVariable UUID id, Authentication authentication) {
        return workflow.workflow(id, authentication);
    }

    @PostMapping("/api/incidents/{id}/accept")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.IncidentWorkflow accept(@PathVariable UUID id, @RequestBody MaintenanceWorkflowService.AcceptRequest request,
            Authentication authentication) {
        return workflow.accept(id, request, authentication);
    }

    @PostMapping("/api/incidents/{id}/review-new-alarms")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.IncidentWorkflow reviewNewAlarms(@PathVariable UUID id,
            @RequestBody MaintenanceWorkflowService.ReviewRequest request, Authentication authentication) {
        return workflow.reviewNewAlarms(id, request, authentication);
    }

    @PostMapping("/api/incidents/{id}/split-new-alarms")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.IncidentWorkflow splitNewAlarms(@PathVariable UUID id,
            @RequestBody MaintenanceWorkflowService.SplitRequest request, Authentication authentication) {
        return workflow.splitNewAlarms(id,request,authentication);
    }

    @PostMapping("/api/incidents/{id}/resume-repair")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.IncidentWorkflow resume(@PathVariable UUID id, @RequestBody MaintenanceWorkflowService.ResumeRequest request,
            Authentication authentication) {
        return workflow.resume(id, request, authentication);
    }

    @PostMapping("/api/incidents/{id}/complete-delivery")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.IncidentWorkflow completeDelivery(@PathVariable UUID id,
            @RequestBody MaintenanceWorkflowService.DeliveryRequest request, Authentication authentication) {
        return workflow.completeDelivery(id, request, authentication);
    }

    @ExceptionHandler(MaintenanceWorkflowService.AmbiguousIncidentException.class)
    public ResponseEntity<Map<String, Object>> ambiguousIncident(MaintenanceWorkflowService.AmbiguousIncidentException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", "AMBIGUOUS_INCIDENT",
                "message", exception.getMessage(), "candidateIncidents", exception.candidates()));
    }

    @ExceptionHandler(MaintenanceWorkflowService.AlarmAssociationRequiredException.class)
    public ResponseEntity<Map<String, Object>> alarmAssociationRequired(
            MaintenanceWorkflowService.AlarmAssociationRequiredException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", "ALARM_ASSOCIATION_REQUIRED",
                "message", exception.getMessage(), "candidateIncidents", exception.candidates(),
                "newActiveAlarms", exception.alarms()));
    }
}
