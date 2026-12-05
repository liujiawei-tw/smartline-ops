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
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor(onConstructor_ = @org.springframework.beans.factory.annotation.Autowired)
public class McpReadTools {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final MonitoringService monitoringService;
    private final com.smartlineops.maintenance.MaintenanceWorkflowService workflowService;
    private final McpUserScopeRegistry scopeRegistry;

    public McpReadTools(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, MonitoringService monitoringService) {
        this(jdbcTemplate, objectMapper, monitoringService, null, null);
    }

    @McpTool(name = "get_maintenance_workflow", description = "查詢指定維修事件的當前進度、設備交付條件及阻擋事項；不會操作設備或結案。", generateOutputSchema = true)
    public Map<String, Object> getMaintenanceWorkflow(
            @McpToolParam(description = "已知事件 UUID") String incidentId,
            @McpToolParam(description = "後端注入的唯讀使用者 scope") String userScope) {
        UUID id;
        try { id = UUID.fromString(incidentId); } catch (Exception ex) { throw ApiException.invalid("incidentId 必須為事件 UUID。"); }
        var auth = scopeRegistry.readAuthentication(userScope);
        var result = workflowService.workflow(id, auth);
        return output(result, List.of("incident:" + id), Instant.now(), List.of());
    }

    @McpTool(name = "list_maintenance_records", description = "精確查詢正式維修歷史，按確認時間由新到舊，回傳總數及分頁；不是相似案例。可指定設備、型號、案件、結果、時間或正文搜尋。", generateOutputSchema = true)
    public Map<String, Object> listMaintenanceRecords(
            @McpToolParam(required = false, description = "精確設備代碼") String equipmentCode,
            @McpToolParam(required = false, description = "精確型號代碼") String modelCode,
            @McpToolParam(required = false, description = "事件 UUID 或 INC 編號") String incidentId,
            @McpToolParam(required = false, description = "RESOLVED、PARTIAL、FAILED 或 UNKNOWN") String result,
            @McpToolParam(required = false, description = "確認時間起點 ISO 8601 含時區，含起點") String from,
            @McpToolParam(required = false, description = "確認時間終點 ISO 8601 含時區，不含終點") String to,
            @McpToolParam(required = false, description = "維修正文、補充紀錄或紀錄編號的文字搜尋") String query,
            @McpToolParam(required = false, description = "頁碼從 0 開始，預設 0") Integer page,
            @McpToolParam(required = false, description = "每頁 1 至 20 筆，預設 5") Integer limit) {
        int size = limit == null ? 5 : limit, index = page == null ? 0 : page;
        if (size < 1 || size > 20 || index < 0 || index > 10000) throw ApiException.invalid("分頁超出範圍。");
        if (result != null && !Set.of("RESOLVED","PARTIAL","FAILED","UNKNOWN").contains(result)) throw ApiException.invalid("結果格式不正確。");
        if (query != null && query.length() > 120) throw ApiException.invalid("搜尋文字不可超過 120 字。");
        java.sql.Timestamp start = queryTime(from), end = queryTime(to);
        if (start != null && end != null && !start.before(end)) throw ApiException.invalid("時間起點須早於終點。");
        String keyword = query == null || query.isBlank() ? null : query.trim().toLowerCase(java.util.Locale.ROOT);
        String where = """
                 FROM maintenance_records r JOIN equipment e ON e.id=r.equipment_id
                 JOIN equipment_models m ON m.id=e.model_id JOIN maintenance_incidents i ON i.id=r.incident_id
                 WHERE (?::varchar IS NULL OR e.code=?) AND (?::varchar IS NULL OR m.code=?)
                   AND (?::varchar IS NULL OR i.id::text=? OR lower(i.incident_no)=lower(?))
                   AND (?::varchar IS NULL OR r.result=?) AND (?::timestamptz IS NULL OR r.confirmed_at>=?)
                   AND (?::timestamptz IS NULL OR r.confirmed_at<?)
                   AND (?::varchar IS NULL OR strpos(lower(r.record_no),?)>0 OR strpos(lower(r.action_taken),?)>0
                     OR strpos(lower(COALESCE(r.report_notes,'')),?)>0 OR strpos(lower(COALESCE(r.confirmed_cause,'')),?)>0)
                """;
        Object[] args = {equipmentCode,equipmentCode,modelCode,modelCode,incidentId,incidentId,incidentId,
                result,result,start,start,end,end,keyword,keyword,keyword,keyword,keyword};
        Long count = jdbcTemplate.queryForObject("SELECT count(*)" + where, Long.class, args);
        List<Object> paged = new ArrayList<>(java.util.Arrays.asList(args)); paged.add(size); paged.add((long) index * size);
        List<Map<String,Object>> rows = jdbcTemplate.queryForList("""
                SELECT r.id,r.record_no,r.incident_id,i.incident_no,e.code AS equipment_code,m.code AS model_code,
                       r.action_taken,r.report_notes,r.result,r.confirmed_at,r.downtime_minutes,r.cause_status,r.confirmed_cause
                """ + where + " ORDER BY r.confirmed_at DESC,r.id ASC LIMIT ? OFFSET ?", paged.toArray());
        long total = count == null ? 0L : count;
        return output(Map.of("records",rows,"page",index,"limit",size,"total",total,"hasMore",(long)(index+1)*size<total),
                rows.stream().map(row -> "record:" + row.get("id")).toList(), Instant.now(),
                rows.isEmpty() ? List.of("沒有符合條件的正式維修紀錄。") : List.of());
    }

    private java.sql.Timestamp queryTime(String value) {
        if (value == null || value.isBlank()) return null;
        try { return java.sql.Timestamp.from(java.time.OffsetDateTime.parse(value).toInstant()); }
        catch (Exception ex) { throw ApiException.invalid("時間須為含時區的 ISO 8601。"); }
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

    @McpTool(name = "list_active_alarms", description = "列出設備或產線的 active 警報 occurrence，最多 50 筆。", generateOutputSchema = true)
    public Map<String, Object> listActiveAlarms(
            @McpToolParam(required = false, description = "設備代碼") String equipmentCode,
            @McpToolParam(required = false, description = "產線代碼") String lineCode) {
        if ((equipmentCode == null || equipmentCode.isBlank()) && (lineCode == null || lineCode.isBlank())) {
            throw ApiException.invalid("必須指定 equipmentCode 或 lineCode。");
        }
        List<ApiDtos.AlarmResponse> alarms;
        if (equipmentCode != null && !equipmentCode.isBlank()) {
            var equipment = monitoringService.equipment(equipmentCode);
            alarms = equipment.activeAlarms();
            if (lineCode != null && !lineCode.isBlank() && !lineCode.equals(equipment.lineCode())) alarms = List.of();
        } else alarms = monitoringService.alarms("ACTIVE", lineCode, 0, 50).items();
        return output(alarms, alarms.stream().map(alarm -> "alarm:" + alarm.occurrenceId()).toList(), Instant.now(),
                alarms.size() >= 50 ? List.of("結果可能截斷；不可據此推算全廠總數。") : List.of());
    }

    @McpTool(name = "list_alarm_history", description = "查詢目前或歷史警報 occurrence，支援精確設備、產線、故障代碼、狀態、發生日期、occurrence UUID；回傳總數及分頁。", generateOutputSchema = true)
    public Map<String,Object> listAlarmHistory(
            @McpToolParam(required = false, description = "設備代碼") String equipmentCode,
            @McpToolParam(required = false, description = "產線代碼") String lineCode,
            @McpToolParam(required = false, description = "故障代碼") String faultCode,
            @McpToolParam(required = false, description = "ACTIVE 或 CLEARED；省略查全部") String status,
            @McpToolParam(required = false, description = "警報 occurrence UUID") String occurrenceId,
            @McpToolParam(required = false, description = "發生時間起點，含時區 ISO 8601") String from,
            @McpToolParam(required = false, description = "發生時間終點（不含），含時區 ISO 8601") String to,
            @McpToolParam(required = false, description = "從 0 開始的頁碼") Integer page,
            @McpToolParam(required = false, description = "每頁 1 至 50 筆，預設 10") Integer limit) {
        int index = page == null ? 0 : page, size = limit == null ? 10 : limit;
        if (index < 0 || index > 10000 || size < 1 || size > 50) throw ApiException.invalid("分頁超出範圍。");
        if (status != null && !Set.of("ACTIVE","CLEARED").contains(status)) throw ApiException.invalid("警報狀態不正確。");
        UUID occurrence = null;
        if (occurrenceId != null) {
            try { occurrence = UUID.fromString(occurrenceId); }
            catch (Exception ex) { throw ApiException.invalid("occurrenceId 必須為 UUID。"); }
        }
        var start = queryTime(from); var end = queryTime(to);
        if (start != null && end != null && !start.before(end)) throw ApiException.invalid("時間起點須早於終點。");
        String where = """
                FROM fault_events f JOIN equipment e ON e.id=f.equipment_id
                JOIN production_lines l ON l.id=e.line_id JOIN equipment_models m ON m.id=e.model_id
                JOIN fault_codes fc ON fc.id=f.fault_code_id
                WHERE (?::varchar IS NULL OR e.code=?) AND (?::varchar IS NULL OR l.code=?)
                  AND (?::varchar IS NULL OR fc.code=?) AND (?::varchar IS NULL OR f.status=?)
                  AND (?::uuid IS NULL OR f.occurrence_id=?)
                  AND (?::timestamptz IS NULL OR f.raised_at>=?) AND (?::timestamptz IS NULL OR f.raised_at<?)
                """;
        Object[] args = {equipmentCode,equipmentCode,lineCode,lineCode,faultCode,faultCode,status,status,
                occurrence,occurrence,start,start,end,end};
        Long count = jdbcTemplate.queryForObject("SELECT count(*) " + where, Long.class, args);
        List<Object> paged = new ArrayList<>(java.util.Arrays.asList(args)); paged.add(size); paged.add((long)index*size);
        List<Map<String,Object>> rows = jdbcTemplate.queryForList("""
                SELECT f.id, f.occurrence_id AS "occurrenceId",e.code AS "equipmentCode",m.code AS "modelCode",
                       fc.code,fc.title,fc.severity,f.status,f.raised_at AS "raisedAt",f.cleared_at AS "clearedAt",
                       f.incident_id AS "incidentId",f.evidence::text AS evidence
                """ + where + " ORDER BY f.raised_at DESC,f.id ASC LIMIT ? OFFSET ?",paged.toArray());
        long total = count == null ? 0L : count;
        return output(Map.of("alarms",rows,"total",total,"page",index,"limit",size,"hasMore",(long)(index+1)*size<total),
                rows.stream().map(row -> "alarm:"+row.get("occurrenceId")).toList(),Instant.now(),
                rows.isEmpty()?List.of("沒有符合條件的警報。"):List.of("歷史事件不代表設備目前狀態；目前狀態請查設備快照。"));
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

    @McpTool(name = "get_maintenance_incident", description = "依事件 UUID 或維修事件編號精確取得事件、關聯警報及維修狀態。", generateOutputSchema = true)
    public Map<String, Object> getMaintenanceIncident(@McpToolParam(description = "事件 UUID 或維修事件編號，例如 INC-0001") String incidentId) {
        String reference = maintenanceReference(incidentId);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(incidentQuery() + " WHERE i.id::text=? OR lower(i.incident_no)=lower(?)", reference, reference);
        if (rows.isEmpty()) return output(Map.of(), List.of(), Instant.now(), List.of("找不到指定維修事件，請確認維修事件編號。"));
        Map<String, Object> incident = normalizeAlarms(rows.getFirst());
        return output(incident, List.of("incident:" + incident.get("id")), Instant.now(), List.of());
    }

    /** 保留舊 Java 呼叫介面。 */
    public Map<String,Object> listMaintenanceIncidents(String equipmentCode,Integer limit) {
        return listMaintenanceIncidents(equipmentCode,null,null,null,0,limit);
    }

    @McpTool(name = "list_maintenance_incidents", description = "精確查詢維修案件，按開立時間排序，支援設備、狀態、開立日期及分頁；回傳總數，每頁最多五筆。", generateOutputSchema = true)
    public Map<String, Object> listMaintenanceIncidents(
            @McpToolParam(required = false, description = "設備代碼") String equipmentCode,
            @McpToolParam(required = false, description = "OPEN、DIAGNOSING、IN_REPAIR、RESOLVED 或 CLOSED") String status,
            @McpToolParam(required = false, description = "開立時間起點，含時區 ISO 8601") String from,
            @McpToolParam(required = false, description = "開立時間終點（不含），含時區 ISO 8601") String to,
            @McpToolParam(required = false, description = "從 0 開始的頁碼") Integer page,
            @McpToolParam(required = false, description = "每頁 1 至 5 筆") Integer limit) {
        int max = maintenanceLimit(limit), index = page == null ? 0 : page;
        if (index < 0 || index > 10000) throw ApiException.invalid("分頁超出範圍。");
        String code = equipmentCode == null || equipmentCode.isBlank() ? null : equipmentCode.trim();
        if (code != null && !code.matches("(?:CV|RB|VS)-\\d{3}")) throw ApiException.invalid("設備代碼格式不正確。");
        if (status != null && !Set.of("OPEN","DIAGNOSING","IN_REPAIR","RESOLVED","CLOSED").contains(status)) throw ApiException.invalid("案件狀態不正確。");
        var start = queryTime(from); var end = queryTime(to);
        if (start != null && end != null && !start.before(end)) throw ApiException.invalid("時間起點須早於終點。");
        String where = " WHERE (?::varchar IS NULL OR e.code=?) AND (?::varchar IS NULL OR i.status=?)"
                + " AND (?::timestamptz IS NULL OR i.opened_at>=?) AND (?::timestamptz IS NULL OR i.opened_at<?)";
        Object[] args = {code,code,status,status,start,start,end,end};
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id" + where, Long.class,args);
        List<Object> paged = new ArrayList<>(java.util.Arrays.asList(args)); paged.add(max); paged.add((long)index*max);
        List<Map<String,Object>> incidents = jdbcTemplate.queryForList(incidentQuery()+where+" ORDER BY i.opened_at DESC,i.id ASC LIMIT ? OFFSET ?",paged.toArray())
                .stream().map(this::normalizeAlarms).toList();
        long total = count == null ? 0L : count;
        return output(Map.of("incidents",incidents,"total",total,"page",index,"limit",max,"hasMore",(long)(index+1)*max<total),
                incidents.stream().map(row -> "incident:"+row.get("id")).toList(),Instant.now(),
                incidents.isEmpty()?List.of("沒有符合條件的維修事件。"):List.of());
    }

    @McpTool(name = "get_maintenance_record", description = "依維修紀錄 UUID 或維修紀錄編號精確查詢已儲存的維修內容、確認原因、結果與關聯警報。", generateOutputSchema = true)
    public Map<String, Object> getMaintenanceRecord(@McpToolParam(description = "維修紀錄 UUID 或編號，例如 MR-0001") String recordId) {
        String reference = maintenanceReference(recordId);
        List<Map<String, Object>> records = jdbcTemplate.queryForList("""
                SELECT r.id,r.record_no,r.incident_id,i.incident_no,r.cause_status,r.confirmed_cause,r.action_taken,r.report_notes,
                       r.result,r.started_at,r.finished_at,r.downtime_minutes,r.confirmed_at,
                       e.code AS equipment_code,m.code AS model_code,
                       COALESCE((SELECT jsonb_agg(jsonb_build_object('occurrenceId',f.occurrence_id,'code',fc.code,
                           'status',f.status,'raisedAt',f.raised_at) ORDER BY f.raised_at,f.id)
                           FROM maintenance_record_fault_events link JOIN fault_events f ON f.id=link.fault_event_id
                           JOIN fault_codes fc ON fc.id=f.fault_code_id WHERE link.maintenance_record_id=r.id),'[]'::jsonb) AS alarms
                  FROM maintenance_records r JOIN maintenance_incidents i ON i.id=r.incident_id
                  JOIN equipment e ON e.id=r.equipment_id JOIN equipment_models m ON m.id=e.model_id
                 WHERE r.id::text=? OR lower(r.record_no)=lower(?)
                """, reference, reference).stream().map(this::normalizeAlarms).toList();
        return output(Map.of("records", records), records.stream().map(row -> "record:" + row.get("id")).toList(), Instant.now(),
                records.isEmpty() ? List.of("找不到指定維修紀錄，請確認維修紀錄編號。") : List.of("原因確認狀態與維修結果須分別判讀，不可將未確認原因視為定論。"));
    }

    private String incidentQuery() {
        return """
                SELECT i.id,i.incident_no,i.status,i.opened_at,i.resolved_at,i.closed_at,i.cause_status,i.confirmed_cause,
                       i.version,e.code AS equipment_code,m.code AS model_code,
                       COALESCE((SELECT jsonb_agg(jsonb_build_object('id',f.id,'occurrenceId',f.occurrence_id,
                           'code',fc.code,'status',f.status,'raisedAt',f.raised_at) ORDER BY f.raised_at)
                           FROM incident_fault_events link JOIN fault_events f ON f.id=link.fault_event_id
                           JOIN fault_codes fc ON fc.id=f.fault_code_id WHERE link.incident_id=i.id),'[]'::jsonb) AS alarms,
                       COALESCE((SELECT jsonb_agg(jsonb_build_object('id',r.id,'record_no',r.record_no,
                           'cause_status',r.cause_status,'confirmed_cause',r.confirmed_cause,'action_taken',r.action_taken,
                           'report_notes',r.report_notes,'result',r.result,'confirmed_at',r.confirmed_at,'downtime_minutes',r.downtime_minutes)
                           ORDER BY r.confirmed_at,r.id) FROM maintenance_records r WHERE r.incident_id=i.id),'[]'::jsonb) AS records
                  FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id
                  JOIN equipment_models m ON m.id=e.model_id
                """;
    }

    private String maintenanceReference(String value) {
        if (value == null || value.isBlank() || value.length() > 64) throw ApiException.invalid("維修編號必填且不可超過 64 字元。");
        // 業務編號與 UUID 都以綁定參數精確比對，不接受自由 SQL 或模糊查詢。
        return value.trim();
    }

    private int maintenanceLimit(Integer value) {
        int limit = value == null ? 5 : value;
        if (limit < 1 || limit > 5) throw ApiException.invalid("limit 必須介於 1 到 5。");
        return limit;
    }

    private Map<String, Object> normalizeAlarms(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>(row);
        result.put("alarms", jsonObjectList(row.get("alarms"), "維修關聯警報資料"));
        result.put("records", jsonObjectList(row.get("records"), "維修正式紀錄資料"));
        return result;
    }

    private List<Map<String,Object>> jsonObjectList(Object value, String label) {
        try {
            if (value == null) return List.of();
            TypeReference<List<Map<String,Object>>> type = new TypeReference<>() { };
            if (value instanceof List<?>) return objectMapper.convertValue(value, type);
            String json = value.toString();
            return json.isBlank() ? List.of() : objectMapper.readValue(json, type);
        }
        catch (Exception exception) { throw new IllegalStateException(label + "格式不正確。", exception); }
    }

    @McpTool(name = "find_similar_maintenance_records", description = "依型號與警報相似度查詢最多五筆歷史維修案例；query 為選填正文文字條件，不是精確設備的最近紀錄。", generateOutputSchema = true)
    public Map<String, Object> findSimilarMaintenanceRecords(
            @McpToolParam(required = false, description = "設備代碼") String equipmentCode,
            @McpToolParam(required = false, description = "設備型號代碼") String modelCode,
            @McpToolParam(required = false, description = "警報代碼") List<String> codes,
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
        String keyword = query == null || query.isBlank() ? null : query.trim().toLowerCase(java.util.Locale.ROOT);
        if (keyword != null && keyword.length() > 120) throw ApiException.invalid("搜尋文字不可超過 120 字。");
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT r.id,r.record_no,r.cause_status,r.confirmed_cause,r.action_taken,r.report_notes,r.result,r.downtime_minutes,
                       r.confirmed_at,e.code AS equipment_code,m.code AS model_code,
                       COALESCE((SELECT jsonb_agg(fc.code ORDER BY fc.code) FROM maintenance_record_fault_events rf
                           JOIN fault_events f ON f.id=rf.fault_event_id JOIN fault_codes fc ON fc.id=f.fault_code_id
                           WHERE rf.maintenance_record_id=r.id),'[]'::jsonb) AS codes
                  FROM maintenance_records r JOIN equipment e ON e.id=r.equipment_id
                  JOIN equipment_models m ON m.id=e.model_id
                 WHERE m.code=? AND (?::varchar IS NULL OR strpos(lower(r.action_taken),?)>0
                   OR strpos(lower(COALESCE(r.report_notes,'')),?)>0 OR strpos(lower(COALESCE(r.confirmed_cause,'')),?)>0)
                 ORDER BY r.confirmed_at DESC,r.id ASC LIMIT 300
                """, resolvedModel, keyword, keyword, keyword, keyword);
        Set<String> requestedCodes = codes == null ? Set.of() : new HashSet<>(codes);
        for (Map<String, Object> row : rows) {
            List<String> rowCodes = parseStringList(row.get("codes"));
            int score = 100 + (int) rowCodes.stream().filter(requestedCodes::contains).count() * 10;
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
