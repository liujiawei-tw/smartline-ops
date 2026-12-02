package com.smartlineops.mcp;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartlineops.maintenance.MaintenanceService;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/** 寫入工具只接受後端在人工確認端點建立的一次性 token。 */
@Component
public class McpWriteTools {

    private final MaintenanceService maintenanceService;

    public McpWriteTools(MaintenanceService maintenanceService) { this.maintenanceService = maintenanceService; }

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
