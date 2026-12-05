package com.smartlineops.monitoring;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class MonitoringService {

    private static final int OFFLINE_AFTER_SECONDS = 15;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    // 延遲快照或心跳不能將舊量測視為即時資料。
    public static boolean staleSnapshot(Instant observed, Instant received) {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(OFFLINE_AFTER_SECONDS);
        return observed == null || received == null || !observed.isAfter(cutoff) || !received.isAfter(cutoff)
                || observed.isAfter(now.plusSeconds(30));
    }

    public ApiDtos.LineListResponse lines() {
        List<ApiDtos.LineSummary> lines = jdbcTemplate.query(
                "SELECT id, code, name FROM production_lines ORDER BY sort_order, code",
                (lineRs, row) -> new ApiDtos.LineSummary(lineRs.getObject("id", UUID.class),
                        lineRs.getString("code"), lineRs.getString("name"), equipmentForLine(lineRs.getString("code"))));
        Instant observedAt = jdbcTemplate.query("SELECT max(observed_at) FROM equipment_status",
                rs -> rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).toInstant() : null);
        return new ApiDtos.LineListResponse(lines, observedAt);
    }

    public ApiDtos.EquipmentDetails equipment(String code) {
        List<ApiDtos.EquipmentDetails> result = jdbcTemplate.query("""
                SELECT e.id, e.code, e.name, l.code AS line_code, m.code AS model_code,
                       s.operating_state, s.metrics, s.observed_at, s.received_at,
                       COALESCE(s.run_id=(SELECT current_run_id FROM industrial_run_state WHERE singleton_id=1),false) AS current_run,
                       up.code AS upstream_code,
                       (SELECT count(*) FROM fault_events f WHERE f.equipment_id=e.id AND f.status='ACTIVE') AS active_count,
                       COALESCE((SELECT jsonb_agg(fc.code ORDER BY fc.code) FROM fault_events f
                         JOIN fault_codes fc ON fc.id=f.fault_code_id WHERE f.equipment_id=e.id AND f.status='ACTIVE'), '[]'::jsonb) AS alarm_codes,
                       (SELECT CASE WHEN count(*) FILTER (WHERE fc.severity='FAULT') > 0 THEN 'FAULT'
                                    WHEN count(*) > 0 THEN 'WARNING' ELSE 'NONE' END
                          FROM fault_events f JOIN fault_codes fc ON fc.id=f.fault_code_id
                         WHERE f.equipment_id=e.id AND f.status='ACTIVE') AS alarm_level
                  FROM equipment e JOIN production_lines l ON l.id=e.line_id
                  JOIN equipment_models m ON m.id=e.model_id
                  LEFT JOIN equipment up ON up.id=e.upstream_equipment_id
                  LEFT JOIN equipment_status s ON s.equipment_id=e.id
                 WHERE e.code=?
                """, (rs, row) -> {
            Instant observed = rs.getTimestamp("observed_at") == null ? null : rs.getTimestamp("observed_at").toInstant();
            Instant received = rs.getTimestamp("received_at") == null ? null : rs.getTimestamp("received_at").toInstant();
            boolean stale = !rs.getBoolean("current_run") || staleSnapshot(observed, received);
            String state = stale ? "OFFLINE" : rs.getString("operating_state");
            List<String> codes = stringList(rs.getObject("alarm_codes"));
            return new ApiDtos.EquipmentDetails(rs.getObject("id", UUID.class), rs.getString("code"),
                    rs.getString("name"), rs.getString("line_code"), rs.getString("model_code"), state,
                    rs.getString("alarm_level"), rs.getInt("active_count"), codes, observed, stale,
                    jsonMap(rs.getString("metrics")), rs.getString("upstream_code"), activeAlarms(rs.getString("code")));
        }, code);
        if (result.isEmpty()) {
            throw ApiException.notFound("找不到指定設備。");
        }
        return result.getFirst();
    }

    public ApiDtos.TelemetryResponse telemetry(String code, int minutes) {
        if (minutes < 1 || minutes > 60) throw ApiException.invalid("minutes 必須介於 1 到 60。");
        UUID equipmentId = equipmentId(code);
        List<ApiDtos.TelemetryItem> items = jdbcTemplate.query("""
                SELECT id, sampled_at, metrics FROM equipment_telemetry
                 WHERE equipment_id=? AND sampled_at >= now() - (? * interval '1 minute')
                 ORDER BY sampled_at
                """, (rs, row) -> new ApiDtos.TelemetryItem(rs.getObject("id", UUID.class),
                rs.getTimestamp("sampled_at").toInstant(), jsonMap(rs.getString("metrics"))), equipmentId, minutes);
        return new ApiDtos.TelemetryResponse(code, items, equipment(code).stale());
    }

    public ApiDtos.PageResponse<ApiDtos.AlarmResponse> alarms(String status, String lineCode, int page, int size) {
        if (!List.of("ACTIVE", "CLEARED").contains(status)) throw ApiException.invalid("status 格式不正確。");
        validatePage(page, size);
        String filter = " WHERE f.status=? AND (?::varchar IS NULL OR l.code=?)";
        Long total = jdbcTemplate.queryForObject("SELECT count(*) FROM fault_events f JOIN equipment e ON e.id=f.equipment_id JOIN production_lines l ON l.id=e.line_id" + filter,
                Long.class, status, lineCode, lineCode);
        List<ApiDtos.AlarmResponse> items = jdbcTemplate.query("""
                SELECT f.id,f.occurrence_id,e.code AS equipment_code,m.code AS model_code,fc.code,fc.title,fc.severity,
                       f.status,f.raised_at,f.cleared_at,f.acknowledged_at,f.incident_id,f.evidence
                  FROM fault_events f JOIN equipment e ON e.id=f.equipment_id
                  JOIN equipment_models m ON m.id=e.model_id JOIN fault_codes fc ON fc.id=f.fault_code_id
                  JOIN production_lines l ON l.id=e.line_id
                """ + filter + " ORDER BY f.raised_at DESC LIMIT ? OFFSET ?",
                (rs, row) -> new ApiDtos.AlarmResponse(rs.getObject("id", UUID.class),
                        rs.getObject("occurrence_id", UUID.class), rs.getString("equipment_code"), rs.getString("model_code"),
                        rs.getString("code"), rs.getString("title"), rs.getString("severity"), rs.getString("status"),
                        instant(rs, "raised_at"), instant(rs, "cleared_at"), instant(rs, "acknowledged_at"),
                        rs.getObject("incident_id", UUID.class), jsonMap(rs.getString("evidence"))),
                status, lineCode, lineCode, size, page * size);
        return page(items, page, size, total == null ? 0 : total);
    }

    public Object currentSnapshot() {
        return lines();
    }

    private List<ApiDtos.EquipmentSummary> equipmentForLine(String lineCode) {
        return jdbcTemplate.query("""
                SELECT e.id,e.code,e.name,l.code AS line_code,m.code AS model_code,
                       COALESCE(s.operating_state,'OFFLINE') AS operating_state,s.observed_at,s.received_at,
                       COALESCE(s.run_id=(SELECT current_run_id FROM industrial_run_state WHERE singleton_id=1),false) AS current_run,
                       (SELECT count(*) FROM fault_events f WHERE f.equipment_id=e.id AND f.status='ACTIVE') AS active_count,
                       COALESCE((SELECT jsonb_agg(fc.code ORDER BY fc.code) FROM fault_events f
                         JOIN fault_codes fc ON fc.id=f.fault_code_id WHERE f.equipment_id=e.id AND f.status='ACTIVE'), '[]'::jsonb) AS alarm_codes,
                       (SELECT CASE WHEN count(*) FILTER (WHERE fc.severity='FAULT') > 0 THEN 'FAULT'
                                    WHEN count(*) > 0 THEN 'WARNING' ELSE 'NONE' END
                          FROM fault_events f JOIN fault_codes fc ON fc.id=f.fault_code_id
                         WHERE f.equipment_id=e.id AND f.status='ACTIVE') AS alarm_level
                  FROM equipment e JOIN production_lines l ON l.id=e.line_id
                  JOIN equipment_models m ON m.id=e.model_id LEFT JOIN equipment_status s ON s.equipment_id=e.id
                 WHERE l.code=? ORDER BY e.position,e.code
                """, (rs, row) -> {
            Instant received = instant(rs, "received_at");
            boolean stale = !rs.getBoolean("current_run") || staleSnapshot(instant(rs, "observed_at"), received);
            return new ApiDtos.EquipmentSummary(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                    rs.getString("line_code"), rs.getString("model_code"), stale ? "OFFLINE" : rs.getString("operating_state"),
                    rs.getString("alarm_level"), rs.getInt("active_count"), stringList(rs.getObject("alarm_codes")),
                    instant(rs, "observed_at"), stale);
        }, lineCode);
    }

    private List<ApiDtos.AlarmResponse> activeAlarms(String code) {
        return jdbcTemplate.query("""
                SELECT f.id,f.occurrence_id,e.code AS equipment_code,m.code AS model_code,fc.code,fc.title,fc.severity,
                       f.status,f.raised_at,f.cleared_at,f.acknowledged_at,f.incident_id,f.evidence
                  FROM fault_events f JOIN equipment e ON e.id=f.equipment_id
                  JOIN equipment_models m ON m.id=e.model_id JOIN fault_codes fc ON fc.id=f.fault_code_id
                 WHERE e.code=? AND f.status='ACTIVE' ORDER BY f.raised_at
                """, (rs, row) -> new ApiDtos.AlarmResponse(rs.getObject("id", UUID.class),
                rs.getObject("occurrence_id", UUID.class), rs.getString("equipment_code"), rs.getString("model_code"),
                rs.getString("code"), rs.getString("title"), rs.getString("severity"), rs.getString("status"),
                instant(rs, "raised_at"), instant(rs, "cleared_at"), instant(rs, "acknowledged_at"),
                rs.getObject("incident_id", UUID.class), jsonMap(rs.getString("evidence"))), code);
    }

    private UUID equipmentId(String code) {
        List<UUID> ids = jdbcTemplate.query("SELECT id FROM equipment WHERE code=?", (rs, row) -> rs.getObject(1, UUID.class), code);
        if (ids.isEmpty()) throw ApiException.notFound("找不到指定設備。");
        return ids.getFirst();
    }

    private Map<String, Object> jsonMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try { return objectMapper.readValue(json, new TypeReference<>() {}); }
        catch (Exception ignored) { return Map.of(); }
    }

    private List<String> stringList(Object json) {
        if (json == null) return List.of();
        try { return objectMapper.readValue(json.toString(), new TypeReference<>() {}); }
        catch (Exception ignored) { return List.of(); }
    }

    private Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        var timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw ApiException.invalid("分頁參數超出允許範圍。");
    }

    private <T> ApiDtos.PageResponse<T> page(List<T> items, int page, int size, long total) {
        return new ApiDtos.PageResponse<>(items, page, size, total,
                total == 0 ? 0 : (int) Math.ceil((double) total / size));
    }
}
