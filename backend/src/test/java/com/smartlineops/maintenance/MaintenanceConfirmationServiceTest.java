package com.smartlineops.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.mcp.McpProtocolClient;
import com.smartlineops.mcp.McpUserScopeRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

@ExtendWith(MockitoExtension.class)
class MaintenanceConfirmationServiceTest {
    @Mock MaintenanceService maintenanceService;
    @Mock MaintenanceWorkflowService workflowService;
    @Mock McpProtocolClient mcpProtocolClient;
    @Mock McpUserScopeRegistry mcpUserScopeRegistry;
    @InjectMocks MaintenanceConfirmationService service;

    private final UUID incidentId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final Authentication engineer = new UsernamePasswordAuthenticationToken("engineer", null,
            List.of(new SimpleGrantedAuthority("ROLE_ENGINEER")));

    @Test
    void saveAttemptIntentPersistsUnknownResultAndKeepsIncidentInRepair() {
        ApiDtos.MaintenanceDraftResponse draft = draft("UNKNOWN");
        ApiDtos.MaintenanceDraftResponse acknowledged = draft("UNKNOWN", 2, true, true);
        ApiDtos.MaintenanceRecordResponse record = record("UNKNOWN");
        when(maintenanceService.getDraft(draftId, engineer)).thenReturn(draft);
        when(maintenanceService.getIncident(incidentId)).thenReturn(incident("IN_REPAIR"));
        when(maintenanceService.patchDraft(draftId, 1, Map.of(),
                Map.of("resultAcknowledged", true, "causeAcknowledged", true), engineer)).thenReturn(acknowledged);
        when(maintenanceService.prepareDraftConfirmation(draftId, 2, 3, engineer)).thenReturn("confirmation-token");
        ApiDtos.IncidentWorkflow workflow = org.mockito.Mockito.mock(ApiDtos.IncidentWorkflow.class);
        when(workflow.blockers()).thenReturn(List.of());
        when(workflowService.workflow(incidentId, engineer)).thenReturn(workflow);
        when(mcpUserScopeRegistry.issue(engineer)).thenReturn("scope");
        when(mcpProtocolClient.call(anyString(), anyString(), anyMap()))
                .thenReturn(new McpProtocolClient.ToolCallResult(null, false, 0));
        when(maintenanceService.confirmedDraftRecord(draftId, engineer)).thenReturn(record);

        ApiDtos.MaintenanceRecordResponse saved = service.confirm(draftId,
                request("SAVE_ATTEMPT", null), engineer);

        assertThat(saved.result()).isEqualTo("UNKNOWN");
        verify(mcpProtocolClient, times(2)).call(anyString(), anyString(), anyMap());
        verify(maintenanceService, never()).resolveAfterConfirmedRecord(incidentId, record.id(), engineer);
        verify(workflowService, never()).completeDelivery(any(), any(), any());
    }

    @Test
    void staleReviewCannotAcknowledgeOrSaveNewerDraft() {
        when(maintenanceService.getDraft(draftId, engineer)).thenReturn(draft("PARTIAL", 2, false, false));
        assertThatThrownBy(() -> service.confirm(draftId, request("SAVE_ATTEMPT", null), engineer))
                .isInstanceOf(ApiException.class).hasFieldOrPropertyWithValue("code", "CONFLICT");
        verify(maintenanceService, never()).patchDraft(any(), anyInt(), anyMap(), anyMap(), any());
        verify(mcpProtocolClient, never()).call(anyString(), anyString(), anyMap());
    }

    @Test
    void saveAttemptRejectsResolvedResultBeforeChangingDraft() {
        when(maintenanceService.getDraft(draftId, engineer)).thenReturn(draft("RESOLVED"));

        assertThatThrownBy(() -> service.confirm(draftId, request("SAVE_ATTEMPT", null), engineer))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("code", "VALIDATION_ERROR");

        verify(maintenanceService, never()).patchDraft(any(), anyInt(), anyMap(), anyMap(), any());
        verify(mcpProtocolClient, never()).call(anyString(), anyString(), anyMap());
    }

    @Test
    void feedbackFailureRetryResumesExistingRecordWithoutReissuingCreate() {
        ApiDtos.MaintenanceRecordResponse record = record("RESOLVED");
        when(maintenanceService.getDraft(draftId, engineer)).thenReturn(draft("RESOLVED"), confirmedDraft(record.id()));
        when(maintenanceService.getIncident(incidentId)).thenReturn(incident("IN_REPAIR"));
        when(maintenanceService.patchDraft(eq(draftId), eq(1), anyMap(), anyMap(), eq(engineer)))
                .thenReturn(draft("RESOLVED", 2, true, true));
        when(maintenanceService.prepareDraftConfirmation(draftId, 2, 3, engineer)).thenReturn("confirmation-token");
        ApiDtos.IncidentWorkflow workflow = org.mockito.Mockito.mock(ApiDtos.IncidentWorkflow.class);
        when(workflow.blockers()).thenReturn(List.of());
        when(workflowService.workflow(incidentId, engineer)).thenReturn(workflow);
        when(mcpUserScopeRegistry.issue(engineer)).thenReturn("scope");
        when(mcpProtocolClient.call(anyString(), anyString(), anyMap())).thenReturn(
                new McpProtocolClient.ToolCallResult(null, false, 0),
                new McpProtocolClient.ToolCallResult(null, true, 503));
        when(maintenanceService.confirmationStatus(draftId, engineer)).thenReturn(
                new ApiDtos.MaintenanceConfirmationResponse(draftId, "INCOMPLETE", record, incidentId,
                        "IN_REPAIR", false, false, "紀錄已建立，附帶回饋待同步", true));
        when(maintenanceService.latestRecordId(incidentId)).thenReturn(record.id());
        MaintenanceConfirmationService.ConfirmRequest request = request("SAVE_REPAIR", null);

        assertThatThrownBy(() -> service.confirm(draftId, request, engineer))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("code", "SERVICE_UNAVAILABLE");
        assertThat(service.confirm(draftId, request, engineer).id()).isEqualTo(record.id());

        verify(mcpProtocolClient, times(2)).call(anyString(), anyString(), anyMap());
        verify(maintenanceService, never()).confirmedDraftRecord(draftId, engineer);
    }

    @Test
    void lostDeliveryResponseRetryReturnsOriginalRecordWithoutReplayingDelivery() {
        ApiDtos.MaintenanceRecordResponse record = record("RESOLVED");
        when(maintenanceService.getDraft(draftId, engineer)).thenReturn(confirmedDraft(record.id()));
        when(maintenanceService.confirmationStatus(draftId, engineer)).thenReturn(
                new ApiDtos.MaintenanceConfirmationResponse(draftId, "COMPLETE", record, incidentId,
                        "CLOSED", true, true, "已完成", false));
        when(maintenanceService.latestRecordId(incidentId)).thenReturn(record.id());
        when(maintenanceService.getIncident(incidentId)).thenReturn(incident("CLOSED"));
        UUID requestId = UUID.randomUUID();
        MaintenanceConfirmationService.ConfirmRequest request = new MaintenanceConfirmationService.ConfirmRequest(
                1, "COMPLETE_DELIVERY", requestId, 3, true,
                new MaintenanceConfirmationService.DeliveryConfirmation(true), null);

        assertThat(service.confirm(draftId, request, engineer).id()).isEqualTo(record.id());
        assertThat(service.confirm(draftId, request, engineer).id()).isEqualTo(record.id());

        // 原 MR 已確認，舊交付核對不可重播；使用者須依最新工作台狀態操作。
        verify(workflowService, never()).completeDelivery(any(), any(), any());
        verify(mcpProtocolClient, never()).call(anyString(), anyString(), anyMap());
        verify(maintenanceService, never()).patchDraft(any(), anyInt(), anyMap(), anyMap(), any());
    }

    private MaintenanceConfirmationService.ConfirmRequest request(String intent,
            MaintenanceConfirmationService.DeliveryConfirmation deliveryConfirmation) {
        return new MaintenanceConfirmationService.ConfirmRequest(1, intent, UUID.randomUUID(), 3, true,
                deliveryConfirmation, null);
    }

    private ApiDtos.MaintenanceDraftResponse draft(String result) { return draft(result, 1, false, false); }

    private ApiDtos.MaintenanceDraftResponse confirmedDraft(UUID recordId) {
        Instant now = Instant.now();
        return new ApiDtos.MaintenanceDraftResponse(draftId, 3, "CONFIRMED",
                Map.of("incidentId", incidentId.toString(), "result", "RESOLVED", "actionTaken", "已檢查設備"),
                List.of(), now.plusSeconds(60), "WORKSPACE", now, true, true, true, recordId, 0);
    }

    private ApiDtos.MaintenanceDraftResponse draft(String result, int version, boolean resultAcknowledged,
            boolean causeAcknowledged) {
        Instant now = Instant.now();
        return new ApiDtos.MaintenanceDraftResponse(draftId, version, "PENDING",
                Map.of("incidentId", incidentId.toString(), "result", result, "actionTaken", "已檢查設備"),
                List.of(), now.plusSeconds(60), "WORKSPACE", now, true, resultAcknowledged,
                causeAcknowledged, null, 0);
    }

    private ApiDtos.IncidentResponse incident(String status) {
        Instant now = Instant.now();
        return new ApiDtos.IncidentResponse(incidentId, "INC-TEST", "CV-001", status, 3,
                List.of(), "UNCONFIRMED", null, now, null, null, now);
    }

    private ApiDtos.MaintenanceRecordResponse record(String result) {
        Instant now = Instant.now();
        return new ApiDtos.MaintenanceRecordResponse(UUID.randomUUID(), "MR-TEST", incidentId, "CV-001",
                "UNCONFIRMED", null, "已檢查設備", result, now, now, 0, now, List.of(), null, "engineer");
    }
}
