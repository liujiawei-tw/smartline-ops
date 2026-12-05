package com.smartlineops.mcp;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartlineops.maintenance.MaintenanceService;
import com.smartlineops.maintenance.MaintenanceControlService;
import com.smartlineops.api.ApiException;
import com.smartlineops.chat.AlarmClearService;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/** 寫入工具只接受後端完成語意與領域驗證後簽發的一次性參數綁定授權。 */
@Component
public class McpWriteTools {

    private final MaintenanceService maintenanceService;
    private final McpUserScopeRegistry userScopeRegistry;
    private final AlarmClearService alarmClearService;
    private final MaintenanceControlService controlService;

    public McpWriteTools(MaintenanceService maintenanceService, McpUserScopeRegistry userScopeRegistry,
                         AlarmClearService alarmClearService, MaintenanceControlService controlService) {
        this.maintenanceService = maintenanceService;
        this.userScopeRegistry = userScopeRegistry;
        this.alarmClearService = alarmClearService;
        this.controlService = controlService;
    }

    @McpTool(name = "create_maintenance_incident", description = "建立報修案件；須由後端在確認使用者操作意圖後提供一次性授權。", generateOutputSchema = true)
    public Map<String, Object> createMaintenanceIncident(
            @McpToolParam(description = "設備代碼") String equipmentCode,
            @McpToolParam(required = false, description = "要關聯的作用中警報 occurrence UUID") List<String> alarmOccurrenceIds,
            @McpToolParam(description = "後端短效使用者 scope，不可由模型產生") String userScope,
            @McpToolParam(description = "後端一次性寫入授權，不可由模型產生") String writeGrant) {
        List<String> alarms = alarmOccurrenceIds == null ? List.of() : List.copyOf(alarmOccurrenceIds);
        Map<String,Object> arguments = Map.of("equipmentCode", equipmentCode, "alarmOccurrenceIds", alarms);
        var authentication = userScopeRegistry.consumeWriteGrant(writeGrant, userScope, "create_maintenance_incident", arguments);
        var incident = maintenanceService.createIncident(new MaintenanceService.IncidentCreate(equipmentCode, alarms, null), authentication);
        return output(incident, List.of("incident:" + incident.id()));
    }

    // 保留既有 Java 呼叫介面；聊天寫入使用下方具版本條件的 MCP 契約。
    public Map<String, Object> saveMaintenanceDraft(String sessionId, String incidentId, Map<String,Object> payload,
            String userScope, String writeGrant) {
        return saveMaintenanceDraft(sessionId, incidentId, payload, null, null, userScope, writeGrant);
    }

    @McpTool(name = "save_maintenance_draft", description = "建立或更新目前報修案件的維修草稿；以案件共用同一份未完成草稿。", generateOutputSchema = true)
    public Map<String, Object> saveMaintenanceDraft(
            @McpToolParam(description = "目前聊天會話 UUID") String sessionId,
            @McpToolParam(required = false, description = "由伺服器選定的報修事件 UUID") String incidentId,
            @McpToolParam(description = "本輪新增或更新的維修欄位") Map<String,Object> payload,
            @McpToolParam(required = false, description = "模型實際讀取的草稿 UUID") String expectedDraftId,
            @McpToolParam(required = false, description = "模型實際讀取的版本；-1 表示尚無草稿") Integer expectedVersion,
            @McpToolParam(description = "後端短效使用者 scope，不可由模型產生") String userScope,
            @McpToolParam(description = "後端一次性寫入授權，不可由模型產生") String writeGrant) {
        Map<String,Object> arguments = new LinkedHashMap<>();
        arguments.put("sessionId", sessionId);
        if (incidentId != null && !incidentId.isBlank()) arguments.put("incidentId", incidentId);
        arguments.put("payload", payload);
        if (expectedDraftId != null) arguments.put("expectedDraftId", expectedDraftId);
        if (expectedVersion != null) arguments.put("expectedVersion", expectedVersion);
        var authentication = userScopeRegistry.consumeWriteGrant(writeGrant, userScope, "save_maintenance_draft", arguments);
        UUID session = parseId(sessionId, "sessionId");
        UUID incident = incidentId == null || incidentId.isBlank() ? null : parseId(incidentId, "incidentId");
        var draft = maintenanceService.saveChatDraft(session, incident, payload,
                expectedDraftId == null ? null : parseId(expectedDraftId, "expectedDraftId"), expectedVersion, authentication);
        return output(draft, draft.payload().get("incidentId") == null ? List.of()
                : List.of("incident:" + draft.payload().get("incidentId")));
    }

    @McpTool(name = "update_maintenance_incident_status", description = "依合法狀態轉移更新報修案件；須具備後端一次性授權。", generateOutputSchema = true)
    public Map<String, Object> updateMaintenanceIncidentStatus(
            @McpToolParam(description = "報修事件 UUID") String incidentId,
            @McpToolParam(description = "目標狀態") String status,
            @McpToolParam(description = "後端短效使用者 scope，不可由模型產生") String userScope,
            @McpToolParam(description = "後端一次性寫入授權，不可由模型產生") String writeGrant) {
        Map<String,Object> arguments = Map.of("incidentId", incidentId, "status", status);
        var authentication = userScopeRegistry.consumeWriteGrant(writeGrant, userScope, "update_maintenance_incident_status", arguments);
        var updated = maintenanceService.advanceIncident(parseId(incidentId, "incidentId"), status, authentication);
        return output(updated, List.of("incident:" + updated.id()));
    }

    @McpTool(name = "preview_alarm_clear", description = "預覽指定設備或報修單關聯的作用中模擬警報；須具備後端一次性授權。", generateOutputSchema = true)
    public Map<String,Object> previewAlarmClear(
            @McpToolParam(description = "設備代碼") String equipmentCode,
            @McpToolParam(required = false, description = "故障代碼清單；省略時須指定全部警報或報修單") List<String> alarmCodes,
            @McpToolParam(description = "是否選取全部作用中警報") Boolean allAlarms,
            @McpToolParam(required = false, description = "由伺服器確認的報修事件 UUID") String incidentId,
            @McpToolParam(description = "後端短效使用者 scope，不可由模型產生") String userScope,
            @McpToolParam(description = "後端一次性寫入授權，不可由模型產生") String writeGrant) {
        Map<String,Object> arguments = new LinkedHashMap<>();
        arguments.put("equipmentCode", equipmentCode);
        arguments.put("alarmCodes", alarmCodes == null ? List.of() : List.copyOf(alarmCodes));
        arguments.put("allAlarms", Boolean.TRUE.equals(allAlarms));
        if (incidentId != null && !incidentId.isBlank()) arguments.put("incidentId", incidentId);
        var authentication = userScopeRegistry.consumeWriteGrant(writeGrant, userScope, "preview_alarm_clear", arguments);
        var preview = alarmClearService.preview(equipmentCode, alarmCodes, Boolean.TRUE.equals(allAlarms),
                incidentId == null || incidentId.isBlank() ? null : parseId(incidentId,"incidentId"), authentication);
        List<String> refs = ((List<?>)preview.get("alarms")).stream().map(value -> "alarm:" + ((Map<?,?>)value).get("occurrenceId")).toList();
        return output(preview, refs);
    }

    @McpTool(name = "confirm_alarm_clear", description = "確認並送出預覽中指定 occurrence 的警報解除命令；會重新驗證警報仍為作用中。", generateOutputSchema = true)
    public Map<String,Object> confirmAlarmClear(
            @McpToolParam(description = "伺服器已保存並由人工核對的完整警報預覽") Map<String,Object> preview,
            @McpToolParam(description = "後端短效使用者 scope，不可由模型產生") String userScope,
            @McpToolParam(description = "後端一次性寫入授權，不可由模型產生") String writeGrant) {
        Map<String,Object> arguments = Map.of("preview",preview);
        var authentication = userScopeRegistry.consumeWriteGrant(writeGrant, userScope, "confirm_alarm_clear", arguments);
        var result = controlService.confirmChatAlarmClear(preview,authentication);
        return output(result, List.of("equipment:"+preview.get("equipmentCode")));
    }

    @McpTool(name = "restore_equipment_operation", description = "人工核對指定維修事件後恢復模擬設備運轉；使用共用控制回執，不會結案。", generateOutputSchema = true)
    public Map<String,Object> restoreEquipmentOperation(
            @McpToolParam(description = "人工核對的事件 UUID") String incidentId,
            @McpToolParam(description = "後端穩定操作 UUID") String clientRequestId,
            @McpToolParam(description = "設備代碼") String equipmentCode,
            @McpToolParam(description = "後端短效使用者 scope") String userScope,
            @McpToolParam(description = "綁定事件、設備及操作的一次性授權") String writeGrant) {
        var authentication = userScopeRegistry.consumeWriteGrant(writeGrant, userScope,
                "restore_equipment_operation", Map.of("incidentId",incidentId,"clientRequestId",clientRequestId,"equipmentCode",equipmentCode));
        UUID incident=parseId(incidentId,"incidentId");
        if (!equipmentCode.equals(maintenanceService.getIncident(incident).equipmentCode()))
            throw ApiException.conflict("事件與設備不一致，請重新核對。");
        var result = controlService.restore(incident,
                new MaintenanceControlService.RestoreRequest(parseId(clientRequestId,"clientRequestId"),true),authentication);
        return output(result, List.of("equipment:" + equipmentCode,"incident:"+incidentId));
    }

    @McpTool(name = "create_maintenance_record", description = "在人工確認草稿後建立正式維修紀錄；需短效一次性確認 token。", generateOutputSchema = true)
    public Map<String, Object> createMaintenanceRecord(
            @McpToolParam(description = "維修草稿 UUID") String draftId,
            @McpToolParam(description = "草稿版本") Integer version,
            @McpToolParam(description = "後端一次性確認 token；不得由模型生成") String confirmationToken) {
        var record = maintenanceService.createDraftRecordFromMcp(parseId(draftId), requiredVersion(version), confirmationToken);
        return output(record, List.of("record:" + record.id()));
    }

    @McpTool(name = "create_diagnosis_feedback", description = "完成已確認草稿中的診斷回饋；需相同的一次性確認 token。", generateOutputSchema = true)
    public Map<String, Object> createDiagnosisFeedback(
            @McpToolParam(description = "維修草稿 UUID") String draftId,
            @McpToolParam(description = "草稿版本") Integer version,
            @McpToolParam(description = "後端一次性確認 token；不得由模型生成") String confirmationToken) {
        UUID feedbackId = maintenanceService.completeDraftFeedbackFromMcp(parseId(draftId), requiredVersion(version), confirmationToken);
        return output(Map.of("feedbackId", feedbackId == null ? "" : feedbackId.toString()),
                feedbackId == null ? List.of() : List.of("feedback:" + feedbackId));
    }

    private UUID parseId(String value) {
        try { return UUID.fromString(value); } catch (Exception exception) { throw new IllegalArgumentException("draftId 必須是 UUID。"); }
    }

    private UUID parseId(String value, String field) {
        try { return UUID.fromString(value); } catch (Exception exception) { throw ApiException.invalid(field + " 必須是 UUID。"); }
    }

    private int requiredVersion(Integer value) {
        if (value == null || value < 0) throw new IllegalArgumentException("version 必須為非負整數。");
        return value;
    }

    private Map<String, Object> output(Object data, List<String> sourceRefs) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("data", data);
        result.put("sourceRefs", sourceRefs);
        result.put("observedAt", Instant.now());
        result.put("warnings", List.of());
        return result;
    }
}
