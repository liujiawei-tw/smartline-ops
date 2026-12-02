package com.smartlineops.mcp;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.monitoring.MonitoringService;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class McpReadTools {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final MonitoringService monitoringService;

    public McpReadTools(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, MonitoringService monitoringService) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.monitoringService = monitoringService;
    }

    @McpTool(name = "list_production_lines", description = "列出產線與設備即時狀態，可選擇特定產線。", generateOutputSchema = true)
    public Map<String, Object> listProductionLines(@McpToolParam(required = false, description = "產線代碼") String lineCode) {
        ApiDtos.LineListResponse all = monitoringService.lines();
        List<ApiDtos.LineSummary> lines = lineCode == null || lineCode.isBlank() ? all.lines()
                : all.lines().stream().filter(line -> line.code().equals(lineCode)).toList();
        return output(lines, List.of(), all.observedAt(), lines.isEmpty() ? List.of("沒有符合條件的產線。") : List.of());
    }

    @McpTool(name = "get_equipment_info", description = "取得設備型號、規格、最新狀態與更新時間。", generateOutputSchema = true)
    public Map<String, Object> getEquipmentInfo(@McpToolParam(description = "設備代碼，例如 CV-001") String equipmentCode) {
        ApiDtos.EquipmentDetails equipment = monitoringService.equipment(equipmentCode);
        Map<String, Object> model = jdbcTemplate.query("SELECT specs FROM equipment_models WHERE code=?",
                rs -> rs.next() ? parseMap(rs.getString(1)) : Map.of(), equipment.modelCode());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("equipment", equipment);
        data.put("modelSpecs", model);
        return output(data, List.of("equipment:" + equipment.code()), equipment.observedAt(),
                equipment.stale() ? List.of("目前狀態已超過資料新鮮度門檻。") : List.of());
    }

    @McpTool(name = "list_active_alarms", description = "列出設備或產線的 active 告警 occurrence，最多 50 筆。", generateOutputSchema = true)
    public Map<String, Object> listActiveAlarms(
            @McpToolParam(required = false, description = "設備代碼") String equipmentCode,
            @McpToolParam(required = false, description = "產線代碼") String lineCode) {
        if ((equipmentCode == null || equipmentCode.isBlank()) && (lineCode == null || lineCode.isBlank())) {
            throw ApiException.invalid("必須指定 equipmentCode 或 lineCode。");
        }
        List<ApiDtos.AlarmResponse> alarms = monitoringService.alarms("ACTIVE", lineCode, 0, 50).items();
        if (equipmentCode != null && !equipmentCode.isBlank()) {
            monitoringService.equipment(equipmentCode);
            alarms = alarms.stream().filter(alarm -> equipmentCode.equals(alarm.equipmentCode())).toList();
        }
        return output(alarms, alarms.stream().map(alarm -> "alarm:" + alarm.occurrenceId()).toList(), Instant.now(), List.of());
    }

    @McpTool(name = "get_equipment_telemetry", description = "取得設備最近 1 至 60 分鐘的取樣；不回傳無上限資料。", generateOutputSchema = true)
    public Map<String, Object> getEquipmentTelemetry(@McpToolParam(description = "設備代碼") String equipmentCode,
                                                      @McpToolParam(description = "分鐘數，範圍 1 至 60") Integer minutes) {
        int requested = minutes == null ? 60 : minutes;
        ApiDtos.TelemetryResponse result = monitoringService.telemetry(equipmentCode, requested);
        return output(result, result.items().stream().map(item -> "telemetry:" + item.id()).toList(), Instant.now(),
                result.stale() ? List.of("目前設備資料已過期或沒有近期取樣。") : List.of());
    }

    @McpTool(name = "get_fault_code_info", description = "依指定型號查詢故障代碼，不跨型號混用。", generateOutputSchema = true)
    public Map<String, Object> getFaultCodeInfo(@McpToolParam(description = "設備型號代碼") String modelCode,
                                                 @McpToolParam(description = "最多 10 個故障代碼") List<String> codes) {
        if (modelCode == null || modelCode.isBlank() || codes == null || codes.isEmpty() || codes.size() > 10) {
            throw ApiException.invalid("modelCode 必填，codes 必須為 1 至 10 個代碼。");
        }
        UUID modelId = jdbcTemplate.query("SELECT id FROM equipment_models WHERE code=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, modelCode);
        if (modelId == null) throw ApiException.notFound("找不到指定型號。");
        List<Map<String, Object>> found = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String code : codes.stream().distinct().toList()) {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT code,title,severity,description FROM fault_codes WHERE model_id=? AND code=?
                    """, modelId, code);
            if (rows.isEmpty()) missing.add(code); else found.add(rows.getFirst());
        }
        return output(Map.of("modelCode", modelCode, "items", found, "notFoundCodes", missing), List.of(), Instant.now(),
                missing.isEmpty() ? List.of() : List.of("部分代碼不屬於指定型號或不存在。"));
    }

    @McpTool(name = "get_maintenance_incident", description = "取得維修事件、關聯告警及維修狀態。", generateOutputSchema = true)
    public Map<String, Object> getMaintenanceIncident(@McpToolParam(description = "事件 UUID") String incidentId) {
        UUID id;
        try { id = UUID.fromString(incidentId); } catch (Exception exception) { throw ApiException.invalid("incidentId 必須是 UUID。"); }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT i.id,i.incident_no,i.status,i.opened_at,i.resolved_at,i.closed_at,i.cause_status,i.confirmed_cause,
                       i.version,e.code AS equipment_code,m.code AS model_code,
                       COALESCE((SELECT jsonb_agg(jsonb_build_object('id',f.id,'occurrenceId',f.occurrence_id,
                           'code',fc.code,'status',f.status,'raisedAt',f.raised_at) ORDER BY f.raised_at)
                           FROM incident_fault_events link JOIN fault_events f ON f.id=link.fault_event_id
                           JOIN fault_codes fc ON fc.id=f.fault_code_id WHERE link.incident_id=i.id),'[]'::jsonb) AS alarms
                  FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id
                  JOIN equipment_models m ON m.id=e.model_id WHERE i.id=?
                """, id);
        if (rows.isEmpty()) throw ApiException.notFound("找不到指定維修事件。");
        Map<String, Object> incident = rows.getFirst();
        return output(incident, List.of("incident:" + id), Instant.now(), List.of());
    }

    @McpTool(name = "find_similar_maintenance_records", description = "依型號與告警代碼查詢最多五筆歷史維修案例。", generateOutputSchema = true)
    public Map<String, Object> findSimilarMaintenanceRecords(
            @McpToolParam(required = false, description = "設備代碼") String equipmentCode,
            @McpToolParam(required = false, description = "設備型號代碼") String modelCode,
            @McpToolParam(required = false, description = "告警代碼") List<String> codes,
            @McpToolParam(required = false, description = "自然語言補充條件") String query,
            @McpToolParam(required = false, description = "結果數 1 至 5") Integer limit) {
        if ((equipmentCode == null || equipmentCode.isBlank()) && (modelCode == null || modelCode.isBlank())) {
            throw ApiException.invalid("必須指定 equipmentCode 或 modelCode。");
        }
        String resolvedModel = modelCode;
        if (equipmentCode != null && !equipmentCode.isBlank()) {
            String fromEquipment = jdbcTemplate.query("SELECT m.code FROM equipment e JOIN equipment_models m ON m.id=e.model_id WHERE e.code=?",
                    rs -> rs.next() ? rs.getString(1) : null, equipmentCode);
            if (fromEquipment == null) throw ApiException.notFound("找不到指定設備。");
            if (resolvedModel != null && !resolvedModel.equals(fromEquipment)) throw ApiException.invalid("設備與型號不一致。");
            resolvedModel = fromEquipment;
        }
        if (codes != null && codes.size() > 10) throw ApiException.invalid("codes 不可超過 10 個。");
        int maxResults = limit == null ? 5 : limit;
        if (maxResults < 1 || maxResults > 5) throw ApiException.invalid("limit 必須介於 1 到 5。");
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT r.id,r.record_no,r.cause_status,r.confirmed_cause,r.action_taken,r.result,r.downtime_minutes,
                       r.confirmed_at,e.code AS equipment_code,m.code AS model_code,
                       COALESCE((SELECT jsonb_agg(fc.code ORDER BY fc.code) FROM maintenance_record_fault_events rf
                           JOIN fault_events f ON f.id=rf.fault_event_id JOIN fault_codes fc ON fc.id=f.fault_code_id
                           WHERE rf.maintenance_record_id=r.id),'[]'::jsonb) AS codes
                  FROM maintenance_records r JOIN equipment e ON e.id=r.equipment_id
                  JOIN equipment_models m ON m.id=e.model_id
                 WHERE m.code=? ORDER BY r.confirmed_at DESC,r.id ASC LIMIT 300
                """, resolvedModel);
        Set<String> requestedCodes = codes == null ? Set.of() : new HashSet<>(codes);
        for (Map<String, Object> row : rows) {
            List<String> rowCodes = parseStringList(row.get("codes"));
            int score = 100 + (int) rowCodes.stream().filter(requestedCodes::contains).count() * 10;
            if ("CONFIRMED".equals(row.get("cause_status"))) score += 5;
            if (equipmentCode != null && equipmentCode.equals(row.get("equipment_code"))) score += 3;
            row.put("similarityScore", score);
            row.put("codes", rowCodes);
        }
        rows.sort(Comparator.<Map<String, Object>>comparingInt(row -> (int) row.get("similarityScore")).reversed()
                .thenComparing(row -> row.get("confirmed_at") == null ? null : row.get("confirmed_at").toString(),
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(row -> row.get("id").toString()));
        List<Map<String, Object>> selected = rows.stream().limit(maxResults).toList();
        List<String> refs = selected.stream().map(row -> "record:" + row.get("id")).toList();
        return output(Map.of("records", selected, "query", query == null ? "" : query), refs, Instant.now(),
                selected.stream().anyMatch(row -> !"CONFIRMED".equals(row.get("cause_status")))
                        ? List.of("案例確認狀態不同，未確認紀錄不得當成已確認根因。") : List.of());
    }

    private Map<String, Object> output(Object data, List<String> sourceRefs, Instant observedAt, List<String> warnings) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("data", data);
        result.put("sourceRefs", sourceRefs);
        result.put("observedAt", observedAt);
        result.put("warnings", warnings);
        return result;
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null) return Map.of();
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception exception) { return Map.of(); }
    }

    private List<String> parseStringList(Object value) {
        if (value == null) return List.of();
        try { return objectMapper.readValue(value.toString(), new TypeReference<>() { }); }
        catch (Exception exception) { return List.of(); }
    }
}
