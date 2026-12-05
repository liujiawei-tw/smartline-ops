package com.smartlineops.chat;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.industrial.IndustrialService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/** 警報預覽與解除由 MCP 寫入工具執行，LLM 只辨識意圖；伺服器綁定並重驗 occurrence。 */
@Service
@RequiredArgsConstructor
public class AlarmClearService {

    private final JdbcTemplate jdbc;
    private final IndustrialService industrial;

    public Map<String,Object> preview(String equipmentCode, List<String> requestedCodes, boolean allAlarms,
                                      UUID incidentId, Authentication authentication) {
        requireOperator(authentication);
        if (equipmentCode == null || equipmentCode.isBlank()) throw ApiException.invalid("請先指定要解除警報的設備。");
        UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, equipmentCode);
        if (equipmentId == null) throw ApiException.notFound("找不到指定設備。");
        if (incidentId != null) {
            Integer matches = jdbc.queryForObject("SELECT count(*) FROM maintenance_incidents WHERE id=? AND equipment_id=?",
                    Integer.class, incidentId, equipmentId);
            if (matches == null || matches != 1) throw ApiException.invalid("報修單與指定設備不一致。");
        }
        List<Map<String,Object>> equipmentBaseline = active(equipmentCode);
        Set<String> linkedIds = incidentId == null ? Set.of() : activeForIncident(incidentId).stream()
                .map(alarm -> text(alarm.get("occurrenceId"))).collect(java.util.stream.Collectors.toSet());
        List<Map<String,Object>> active = incidentId == null ? equipmentBaseline : equipmentBaseline.stream()
                .filter(alarm -> linkedIds.contains(text(alarm.get("occurrenceId")))).toList();
        List<String> codes = requestedCodes == null ? List.of() : requestedCodes.stream().filter(value -> value != null && !value.isBlank())
                .map(value -> value.toUpperCase(java.util.Locale.ROOT)).distinct().toList();
        boolean selectAll = allAlarms || incidentId != null && codes.isEmpty();
        if (!selectAll && codes.isEmpty()) throw ApiException.invalid("請指定警報代碼，或說明要解除這張報修單的相關警報。");
        List<Map<String,Object>> selected = active.stream().filter(alarm -> selectAll || codes.contains(alarm.get("code"))).toList();
        if (selected.isEmpty() || !selectAll && selected.size() != codes.size()) {
            throw ApiException.conflict("指定的警報目前未作用中。設備目前作用中的警報：" +
                    active.stream().map(alarm -> alarm.get("code")).distinct().toList());
        }
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("equipmentCode", equipmentCode);
        result.put("incidentId", incidentId == null ? "" : incidentId.toString());
        result.put("alarms", selected);
        result.put("previewedAt", Instant.now());
        result.put("previewId", UUID.randomUUID().toString());
        result.put("equipmentBaselineOccurrenceIds", equipmentBaseline.stream().map(alarm -> text(alarm.get("occurrenceId"))).sorted().toList());
        result.put("snapshotRunId", jdbc.query("SELECT run_id FROM equipment_status WHERE equipment_id=?",
                rs -> rs.next() && rs.getObject(1) != null ? rs.getObject(1).toString() : "", equipmentId));
        return result;
    }

    public ApiDtos.CommandResponse confirm(String equipmentCode, List<Map<String,Object>> previewedAlarms,
                                            Authentication authentication) {
        return confirmInternal(null, equipmentCode, previewedAlarms, authentication);
    }

    /** 以已保存的工作流程請求 ID 送出命令，保留既有 occurrence 重驗。 */
    public ApiDtos.CommandResponse confirm(UUID commandId, String equipmentCode, List<Map<String,Object>> previewedAlarms,
                                            Authentication authentication) {
        return confirmInternal(commandId, equipmentCode, previewedAlarms, authentication);
    }

    private ApiDtos.CommandResponse confirmInternal(UUID commandId, String equipmentCode, List<Map<String,Object>> previewedAlarms,
                                                     Authentication authentication) {
        requireOperator(authentication);
        if (equipmentCode == null || equipmentCode.isBlank() || previewedAlarms == null || previewedAlarms.isEmpty()) {
            throw ApiException.invalid("沒有可確認的警報解除預覽，請重新查詢作用中的警報。");
        }
        List<Map<String,Object>> current = active(equipmentCode);
        Map<String,String> expectedIds = new LinkedHashMap<>();
        List<String> codes = new ArrayList<>();
        for (Map<String,Object> alarm : previewedAlarms) {
            String code = text(alarm.get("code"));
            String occurrence = text(alarm.get("occurrenceId"));
            if (code == null || occurrence == null || current.stream().noneMatch(item ->
                    code.equals(item.get("code")) && occurrence.equals(item.get("occurrenceId")))) {
                throw ApiException.conflict("警報狀態已改變，解除範圍不再符合預覽；請重新確認。");
            }
            codes.add(code);
            expectedIds.put(code, occurrence);
        }
        ApiDtos.CommandRequest request = new ApiDtos.CommandRequest("CLEAR_ALARM", equipmentCode,
                codes.stream().distinct().toList(), null);
        return commandId == null ? industrial.sendCommand(request, expectedIds)
                : industrial.sendCommand(commandId, request, expectedIds);
    }

    /** 恢復只接受無作用中警報的單一設備，工業端再以空 occurrence 集合防止競態。 */
    public ApiDtos.CommandResponse restore(String equipmentCode, Authentication authentication) {
        return restoreInternal(null, equipmentCode, authentication);
    }

    /** 以已保存的工作流程請求 ID 恢復運轉，保留既有無作用中警報檢查。 */
    public ApiDtos.CommandResponse restore(UUID commandId, String equipmentCode, Authentication authentication) {
        return restoreInternal(commandId, equipmentCode, authentication);
    }

    private ApiDtos.CommandResponse restoreInternal(UUID commandId, String equipmentCode, Authentication authentication) {
        requireOperator(authentication);
        if (equipmentCode == null || equipmentCode.isBlank()) throw ApiException.invalid("請指定恢復設備。");
        Integer exists = jdbc.queryForObject("SELECT count(*) FROM equipment WHERE code=?", Integer.class, equipmentCode);
        if (exists == null || exists != 1) throw ApiException.notFound("找不到指定設備。");
        if (!active(equipmentCode).isEmpty()) throw ApiException.conflict("設備仍有作用中警報，請先解除並重新確認。");
        ApiDtos.CommandRequest request = new ApiDtos.CommandRequest("RESTORE", equipmentCode, null, null);
        return commandId == null ? industrial.sendCommand(request, Map.of())
                : industrial.sendCommand(commandId, request, Map.of());
    }

    public IndustrialService.CommandEvidence reconcileCommand(UUID commandId) {
        return industrial.reconcileCommand(commandId);
    }

    private List<Map<String,Object>> active(String equipmentCode) {
        return jdbc.query("""
                SELECT f.occurrence_id,fc.code FROM fault_events f
                JOIN equipment e ON e.id=f.equipment_id JOIN fault_codes fc ON fc.id=f.fault_code_id
                WHERE e.code=? AND f.status='ACTIVE' ORDER BY fc.code,f.raised_at
                """, (rs,n) -> Map.<String,Object>of("code",rs.getString("code"),"occurrenceId",rs.getObject("occurrence_id").toString()),
                equipmentCode);
    }

    private List<Map<String,Object>> activeForIncident(UUID incidentId) {
        return jdbc.query("""
                SELECT f.occurrence_id,fc.code FROM incident_fault_events link
                JOIN fault_events f ON f.id=link.fault_event_id JOIN fault_codes fc ON fc.id=f.fault_code_id
                WHERE link.incident_id=? AND f.status='ACTIVE' ORDER BY fc.code,f.raised_at
                """, (rs,n) -> Map.<String,Object>of("code",rs.getString("code"),"occurrenceId",rs.getObject("occurrence_id").toString()),
                incidentId);
    }

    private void requireOperator(Authentication authentication) {
        if (authentication == null || authentication.getAuthorities().stream().map(authority -> authority.getAuthority())
                .noneMatch(value -> Set.of("ROLE_ENGINEER","ROLE_ADMIN").contains(value))) {
            throw ApiException.forbidden("解除模擬警報需要維修工程師或管理者權限。");
        }
    }

    private String text(Object value) { return value == null ? null : value.toString(); }
}
