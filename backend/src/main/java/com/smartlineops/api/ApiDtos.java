package com.smartlineops.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ApiDtos {

    private ApiDtos() {
    }

    public record ErrorResponse(String code, String message, UUID requestId, Map<String, String> fieldErrors) {
    }

    public record PageResponse<T>(List<T> items, int page, int size, long totalElements, int totalPages) {
    }

    public record UserResponse(UUID id, String username, String role) {
    }

    public record CsrfResponse(String token, String headerName) {
    }

    public record LineListResponse(List<LineSummary> lines, Instant observedAt) {
    }

    public record LineSummary(UUID id, String code, String name, List<EquipmentSummary> equipment) {
    }

    public record EquipmentSummary(
            UUID id,
            String code,
            String name,
            String lineCode,
            String modelCode,
            String operatingState,
            String alarmLevel,
            int activeAlarmCount,
            List<String> activeAlarmCodes,
            Instant observedAt,
            boolean stale) {
    }

    public record EquipmentDetails(
            UUID id,
            String code,
            String name,
            String lineCode,
            String modelCode,
            String operatingState,
            String alarmLevel,
            int activeAlarmCount,
            List<String> activeAlarmCodes,
            Instant observedAt,
            boolean stale,
            Map<String, Object> metrics,
            String upstreamEquipmentCode,
            List<AlarmResponse> activeAlarms) {
    }

    public record AlarmResponse(
            UUID id,
            UUID occurrenceId,
            String equipmentCode,
            String modelCode,
            String code,
            String title,
            String severity,
            String status,
            Instant raisedAt,
            Instant clearedAt,
            Instant acknowledgedAt,
            UUID incidentId,
            Map<String, Object> evidence) {
    }

    public record TelemetryItem(UUID id, Instant sampledAt, Map<String, Object> metrics) {
    }

    public record TelemetryResponse(String equipmentCode, List<TelemetryItem> items, boolean stale) {
    }

    public record SourceRef(
            String id,
            String type,
            String title,
            String locator,
            String snippet,
            UUID documentId,
            Integer version,
            UUID recordId,
            Instant observedAt) {
    }

    public record KnowledgeDocumentSummary(UUID id, UUID logicalDocumentId, String title, String filename,
                                           String documentType, String modelCode, int version, String status,
                                           Instant createdAt, long chunkCount, String errorSummary, boolean currentVersion) {
        public KnowledgeDocumentSummary(UUID id, UUID logicalDocumentId, String title, String filename,
                String documentType, String modelCode, int version, String status,
                Instant createdAt, long chunkCount, String errorSummary) {
            this(id, logicalDocumentId, title, filename, documentType, modelCode, version, status, createdAt, chunkCount, errorSummary, false);
        }
    }

    public record KnowledgeUploadResponse(UUID documentId, String status) {
    }

    public record KnowledgeRetrievedChunk(UUID chunkId, UUID documentId, UUID logicalDocumentId, String title,
                                          String documentType, String modelCode, int version, String content,
                                          Map<String, Object> location, double similarity) {
    }

    public record IncidentResponse(UUID id, String incidentNo, String equipmentCode, String status, int version,
                                   List<UUID> alarmOccurrenceIds, String causeStatus, String confirmedCause,
                                   Instant openedAt, Instant resolvedAt, Instant closedAt, Instant startedAt,
                                   String equipmentName, String modelCode, String assignedUserName, Instant updatedAt) {
        public IncidentResponse(UUID id, String incidentNo, String equipmentCode, String status, int version,
                                List<UUID> alarmOccurrenceIds, String causeStatus, String confirmedCause,
                                Instant openedAt, Instant resolvedAt, Instant closedAt, Instant startedAt) {
            this(id, incidentNo, equipmentCode, status, version, alarmOccurrenceIds, causeStatus, confirmedCause,
                    openedAt, resolvedAt, closedAt, startedAt, null, null, null, openedAt);
        }
    }

    public record IncidentSummaryResponse(UUID id, String incidentNo, String equipmentCode, String equipmentName,
                                          String modelCode, String status, Instant openedAt, Instant startedAt,
                                          Instant closedAt, Instant updatedAt, int version, int alarmCount,
                                          List<Map<String, Object>> alarmPreview, int activityCount, int recordCount,
                                          Map<String, Object> latestActivity, String assignedUserName) {
        public IncidentSummaryResponse(UUID id, String incidentNo, String equipmentCode, String equipmentName,
                String modelCode, String status, Instant openedAt, Instant startedAt, Instant closedAt,
                Instant updatedAt, int version, int alarmCount, List<Map<String, Object>> alarmPreview,
                int activityCount, int recordCount, Map<String, Object> latestActivity) {
            this(id, incidentNo, equipmentCode, equipmentName, modelCode, status, openedAt, startedAt, closedAt,
                    updatedAt, version, alarmCount, alarmPreview, activityCount, recordCount, latestActivity, null);
        }
    }

    public record IncidentSummaryCounts(long active, long pendingClose, long closed) { }

    public record IncidentWorkflowIncident(UUID id, String incidentNo, String status, int version, String equipmentCode,
                                           Instant openedAt, Instant startedAt, Instant resolvedAt, Instant closedAt,
                                           String assignedUserName) { }

    public record WorkflowEquipment(String code, String name, Instant lastObservedAt, Instant serverTime,
                                    String freshness, String operatingState, String snapshotIdentity) { }

    public record AlarmSummary(UUID occurrenceId, String code, String title, String status,
                               Instant raisedAt, Instant clearedAt, String severity, UUID incidentId) {
        public AlarmSummary(UUID occurrenceId, String code, String title, String status, Instant raisedAt, Instant clearedAt) {
            this(occurrenceId,code,title,status,raisedAt,clearedAt,null,null);
        }
    }

    public record DeliveryStatus(boolean monitoringValid, boolean noActiveAlarms, boolean running,
                                 boolean humanConfirmed, boolean canConfirmDelivery) { }

    public record WorkflowBlocker(String code, String message, String nextAction, Integer count,
                                  Instant at, Integer latestVersion) { }

    public record IncidentWorkflow(IncidentWorkflowIncident incident, String displayStatus, WorkflowEquipment equipment,
                                  List<AlarmSummary> linkedAlarms, List<AlarmSummary> newActiveAlarms,
                                  List<AlarmSummary> activeAlarms, MaintenanceRecordResponse latestRecord,
                                  DeliveryStatus delivery, List<String> allowedActions,
                                  List<WorkflowBlocker> blockers, String nextAction, Instant updatedAt) { }

    public record MaintenanceResolveResponse(UUID incidentId, UUID recordId) { }

    public record MaintenanceActivityResponse(UUID id, String kind, String actor, Instant occurredAt,
                                              Map<String, Object> payload, UUID clientEventId) {
        public MaintenanceActivityResponse(UUID id, String kind, String actor, Instant occurredAt, Map<String, Object> payload) {
            this(id, kind, actor, occurredAt, payload, null);
        }
    }

    public record MaintenanceRecordResponse(UUID id, String recordNo, UUID incidentId, String equipmentCode,
                                             String causeStatus, String confirmedCause, String actionTaken,
                                             String result, Instant startedAt, Instant finishedAt, Integer downtimeMinutes,
                                             Instant confirmedAt, List<UUID> alarmOccurrenceIds, String notes, String confirmedBy) {
        public MaintenanceRecordResponse(UUID id, String recordNo, UUID incidentId, String equipmentCode,
                                         String causeStatus, String confirmedCause, String actionTaken, String result,
                                         Instant startedAt, Instant finishedAt, Integer downtimeMinutes, Instant confirmedAt,
                                         List<UUID> alarmOccurrenceIds, String notes) {
            this(id, recordNo, incidentId, equipmentCode, causeStatus, confirmedCause, actionTaken, result, startedAt,
                    finishedAt, downtimeMinutes, confirmedAt, alarmOccurrenceIds, notes, null);
        }
    }

    public record MaintenanceDraftResponse(UUID id, int version, String state, Map<String, Object> payload,
                                           List<String> missingFields, Instant expiresAt, String origin, Instant updatedAt,
                                           boolean isCurrent, boolean resultAcknowledged, boolean causeAcknowledged,
                                           UUID recordId, int legacyConflictCount) {
        public MaintenanceDraftResponse(UUID id, int version, String state, Map<String, Object> payload,
                                        List<String> missingFields, Instant expiresAt) {
            this(id, version, state, payload, missingFields, expiresAt, "CHAT", expiresAt, true,
                    false, false, null, 0);
        }
    }

    public record MaintenanceConfirmationResponse(UUID draftId, String phase, MaintenanceRecordResponse record,
                                                  UUID incidentId, String incidentStatus, boolean feedbackComplete,
                                                  boolean statusComplete, String message, boolean retryable) { }

    public record MaintenanceDraftAlternateResponse(UUID id, int version, String state, String origin,
            Map<String, Object> payload, Instant updatedAt, boolean resultAcknowledged, boolean causeAcknowledged,
            UUID recordId) { }

    public record FeedbackResponse(UUID id, Instant confirmedAt) {
    }

    public record ChatSessionResponse(UUID id, String title, String equipmentCode, UUID incidentId,
                                     Instant createdAt, Instant updatedAt) {
    }

    public record ChatMessageListItem(UUID id, String role, String content, Map<String, Object> structuredResult,
                                      List<SourceRef> sourceRefs, List<Map<String, Object>> toolTrace, Instant createdAt) {
    }

    public record ChatReply(UUID messageId, UUID sessionId, Map<String, Object> result, List<SourceRef> sources,
                            List<Map<String, Object>> toolTrace, MaintenanceDraftResponse draft) {
    }

    public record CommandRequest(String command, String equipmentCode, List<String> codes, String scenarioId) {
    }

    public record CommandResponse(UUID commandId, boolean accepted) {
    }

    public record RunRegistration(UUID runId, Instant startedAt) {
    }

    public record RunRegistrationResponse(UUID runId, boolean accepted) {
    }

    public record IndustrialSnapshot(
            UUID eventId,
            UUID runId,
            long sequence,
            Instant observedAt,
            List<EquipmentSnapshot> equipment) {
    }

    public record EquipmentSnapshot(
            String equipmentCode,
            String operatingState,
            Map<String, Object> metrics,
            List<ActiveAlarmSnapshot> activeAlarms) {
    }

    public record ActiveAlarmSnapshot(String code, UUID occurrenceId, Instant raisedAt) {
    }

    public record SnapshotAck(UUID eventId, boolean accepted, boolean duplicate) {
    }
}
