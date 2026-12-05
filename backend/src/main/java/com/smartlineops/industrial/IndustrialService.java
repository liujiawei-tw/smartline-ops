package com.smartlineops.industrial;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.config.SmartLineOpsProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.http.HttpStatusCode;

@Service
@RequiredArgsConstructor
@Slf4j
public class IndustrialService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final RestClient industrialRestClient;
    private final SmartLineOpsProperties properties;

    @Transactional
    public ApiDtos.RunRegistrationResponse registerRun(ApiDtos.RunRegistration request) {
        if (request.runId() == null || request.startedAt() == null) throw ApiException.invalid("runId 與 startedAt 為必填。");
        // 鎖住 singleton 保證切換序列化；registry 永久保留歷代 UUID，避免舊訊號復活覆蓋新狀態。
        jdbcTemplate.queryForObject("SELECT current_run_id FROM industrial_run_state WHERE singleton_id=1 FOR UPDATE",
                (rs, row) -> rs.getObject("current_run_id", UUID.class));
        int registered = jdbcTemplate.update("""
                INSERT INTO industrial_run_registry(run_id,started_at) VALUES (?,?)
                ON CONFLICT (run_id) DO NOTHING
                """, request.runId(), Timestamp.from(request.startedAt()));
        if (registered == 0) {
            throw ApiException.conflict("執行 run 不可重複註冊。");
        }
        jdbcTemplate.update("UPDATE industrial_run_state SET current_run_id=?,last_sequence=0,updated_at=now() WHERE singleton_id=1", request.runId());
        return new ApiDtos.RunRegistrationResponse(request.runId(), true);
    }

    @Transactional
    public ApiDtos.SnapshotAck acceptSnapshot(ApiDtos.IndustrialSnapshot snapshot) {
        validateSnapshot(snapshot);
        RunState current = jdbcTemplate.queryForObject(
                "SELECT current_run_id,last_sequence FROM industrial_run_state WHERE singleton_id=1 FOR UPDATE",
                (rs, row) -> new RunState(rs.getObject("current_run_id", UUID.class), rs.getLong("last_sequence")));
        Integer receipt = jdbcTemplate.query("SELECT 1 FROM industrial_event_receipts WHERE event_id=?",
                rs -> rs.next() ? rs.getInt(1) : null, snapshot.eventId());
        if (receipt != null) return new ApiDtos.SnapshotAck(snapshot.eventId(), true, true);
        if (current == null || !snapshot.runId().equals(current.runId())) {
            throw ApiException.conflict("此 run 已退休或尚未註冊，狀態未更新。");
        }
        if (snapshot.sequence() <= current.lastSequence()) {
            throw ApiException.conflict("snapshot sequence 已過期，狀態未更新。");
        }
        boolean runSequenceGap = snapshot.sequence() - current.lastSequence() > 1;

        List<String> changedEquipment = new ArrayList<>();
        List<String> changedAlarms = new ArrayList<>();
        for (ApiDtos.EquipmentSnapshot equipment : snapshot.equipment()) {
            EquipmentRef ref = equipmentRef(equipment.equipmentCode());
            validateOperatingState(equipment.operatingState());
            EquipmentProgress previousProgress = equipmentProgress(ref.equipmentId());
            List<String> gapTypes = new ArrayList<>();
            if (runSequenceGap) gapTypes.add("SEQUENCE_GAP");
            if (previousProgress != null && previousProgress.runId() != null) {
                if (!previousProgress.runId().equals(snapshot.runId())) {
                    gapTypes.add("RUN_CHANGE");
                } else if (snapshot.sequence() - previousProgress.sequence() > 1) {
                    gapTypes.add("EQUIPMENT_SEQUENCE_GAP");
                }
            }
            Map<String, ExistingAlarm> existing = activeAlarms(ref.equipmentId());
            Map<String, ApiDtos.ActiveAlarmSnapshot> incoming = new HashMap<>();
            Set<UUID> occurrenceIds = new HashSet<>();
            for (ApiDtos.ActiveAlarmSnapshot alarm : equipment.activeAlarms()) {
                if (alarm.code() == null || alarm.occurrenceId() == null || alarm.raisedAt() == null) {
                    throw ApiException.invalid("警報代碼、occurrenceId 與 raisedAt 為必填。");
                }
                if (!occurrenceIds.add(alarm.occurrenceId())) throw ApiException.invalid("同一設備的 occurrenceId 不可重複。");
                validateFaultCode(ref.modelId(), alarm.code());
                if (alarm.raisedAt().isAfter(snapshot.observedAt())) throw ApiException.invalid("raisedAt 不可晚於 observedAt。");
                if (incoming.putIfAbsent(alarm.code(), alarm) != null) {
                    throw ApiException.invalid("同一設備快照不可重複包含相同故障代碼。");
                }
            }
            changedEquipment.add(equipment.equipmentCode());
            if (!existing.keySet().equals(incoming.keySet())) changedAlarms.add(equipment.equipmentCode());
            // 快照是完整 active 集合；省略代表解除，清除時間只採本次觀測時間，不推估缺口內的時間。
            for (Map.Entry<String, ExistingAlarm> entry : existing.entrySet()) {
                if (!incoming.containsKey(entry.getKey())) {
                    if (gapTypes.isEmpty()) {
                        jdbcTemplate.update("UPDATE fault_events SET status='CLEARED',cleared_at=? WHERE id=? AND status='ACTIVE'",
                                Timestamp.from(snapshot.observedAt()), entry.getValue().id());
                    } else {
                        // 將缺口資訊合併進原 evidence，保留警報既有來源及其他證據。
                        jdbcTemplate.update("""
                                UPDATE fault_events
                                   SET status='CLEARED',cleared_at=?,evidence=COALESCE(evidence,'{}'::jsonb)||?::jsonb
                                 WHERE id=? AND status='ACTIVE'
                                """, Timestamp.from(snapshot.observedAt()),
                                dataGapEvidence(gapTypes, previousProgress, current, snapshot), entry.getValue().id());
                    }
                } else if (!entry.getValue().occurrenceId().equals(incoming.get(entry.getKey()).occurrenceId())) {
                    throw ApiException.conflict("同碼 active 警報不得在未觀測到解除時更換 occurrenceId。");
                }
            }
            for (ApiDtos.ActiveAlarmSnapshot alarm : incoming.values()) {
                if (!existing.containsKey(alarm.code())) {
                    UUID faultCodeId = jdbcTemplate.queryForObject("SELECT id FROM fault_codes WHERE model_id=? AND code=?",
                            UUID.class, ref.modelId(), alarm.code());
                    UUID eventId = UUID.randomUUID();
                    jdbcTemplate.update("""
                            INSERT INTO fault_events(id,equipment_id,fault_code_id,occurrence_id,raised_at,status,evidence,synthetic)
                            VALUES (?,?,?,?,?,'ACTIVE',?::jsonb,true)
                            """, eventId, ref.equipmentId(), faultCodeId, alarm.occurrenceId(),
                            Timestamp.from(alarm.raisedAt()), json(Map.of("source", "industrial_snapshot")));
                }
            }
            updateStatus(ref.equipmentId(), equipment, snapshot);
        }
        jdbcTemplate.update("UPDATE industrial_run_state SET last_sequence=?,updated_at=now() WHERE singleton_id=1",
                snapshot.sequence());
        jdbcTemplate.update("INSERT INTO industrial_event_receipts(event_id,run_id,received_at) VALUES (?,?,now())",
                snapshot.eventId(), snapshot.runId());
        eventPublisher.publishEvent(new IndustrialSnapshotAccepted(snapshot.eventId(), snapshot.sequence(), List.copyOf(changedEquipment), List.copyOf(changedAlarms)));
        return new ApiDtos.SnapshotAck(snapshot.eventId(), true, false);
    }

    public ApiDtos.CommandResponse sendCommand(ApiDtos.CommandRequest request) {
        return sendCommand(request, null);
    }

    /** 對話確認僅能解除預覽中的同一次警報，避免復發警報被舊確認清除。 */
    public ApiDtos.CommandResponse sendCommand(ApiDtos.CommandRequest request, Map<String,String> expectedOccurrences) {
        return sendCommand(UUID.randomUUID(), request, expectedOccurrences);
    }

    /** 由持久化操作回執提供穩定命令 ID；重試同一工作流程請求不得產生新命令身分。 */
    public ApiDtos.CommandResponse sendCommand(UUID commandId, ApiDtos.CommandRequest request,
                                                Map<String,String> expectedOccurrences) {
        if (commandId == null) throw ApiException.invalid("commandId 為必填。");
        validateCommand(request);
        Map<String, Object> payload = new HashMap<>();
        payload.put("commandId", commandId);
        payload.put("command", request.command());
        if (expectedOccurrences != null) payload.put("expectedOccurrences", expectedOccurrences);
        if (request.equipmentCode() != null) payload.put("equipmentCode", request.equipmentCode());
        if (request.codes() != null) payload.put("codes", request.codes());
        if (request.scenarioId() != null) payload.put("scenarioId", request.scenarioId());
        try {
            var response = industrialRestClient.post().uri("/dashboard/industrial/commands")
                    .header("X-Industrial-Secret", properties.getSecurity().getIndustrialSecret()).body(payload).retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> {
                        log.warn("工業模擬命令 HTTP 失敗 status={}", res.getStatusCode().value());
                        throw ApiException.unavailable("工業模擬服務目前無法接受命令。");
                    }).toEntity(Map.class);
            Object accepted = response.getBody() == null ? null : response.getBody().get("accepted");
            Object echoedId = response.getBody() == null ? null : response.getBody().get("commandId");
            // 不接受其他命令的回覆；未知回覆交由持久回執續作核對。
            if (!Boolean.TRUE.equals(accepted) || !commandId.toString().equals(String.valueOf(echoedId))) {
                log.warn("工業模擬服務回覆未接受 status={} bodyPresent={}", response.getStatusCode().value(), response.getBody() != null);
                throw ApiException.unavailable("工業模擬服務尚未接受命令。");
            }
            return new ApiDtos.CommandResponse(commandId, true);
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("工業模擬命令例外 type={} message={}", exception.getClass().getSimpleName(), safeExceptionMessage(exception));
            throw ApiException.unavailable("工業模擬服務目前無法連線。");
        }
    }

    /** 查得工業端已持久化的終態，或原子封存尚未到達的命令 ID。通訊不明時不能推定終態。 */
    public CommandEvidence reconcileCommand(UUID commandId) {
        if (commandId == null) return null;
        try {
            var response = industrialRestClient.post().uri("/dashboard/industrial/commands")
                    .header("X-Industrial-Secret", properties.getSecurity().getIndustrialSecret())
                    .body(Map.of("command","RECONCILE_CONTROL","commandId",commandId.toString()))
                    .retrieve().toEntity(Map.class);
            Map<?,?> body=response.getBody();
            if(body==null || !commandId.toString().equals(body.get("commandId"))
                    || !(body.get("outcome") instanceof String outcome) || !Set.of("APPLIED","SEALED").contains(outcome)
                    || !(body.get("runId") instanceof String run) || !(body.get("sequence") instanceof Number sequence)
                    || sequence.longValue()<0) return null;
            return new CommandEvidence(outcome, UUID.fromString(run), sequence.longValue());
        } catch (Exception cause) {
            // 舊版工業端、斷線及不完整回覆一律保留 PENDING；不可盲目重送控制。
            return null;
        }
    }

    public record CommandEvidence(String outcome, UUID runId, long sequence) { }

    private String safeExceptionMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) return "（無訊息）";
        String sanitized = message
                .replaceAll("(?i)(secret|token|password|api[-_]?key|authorization)(\\s*[:=]\\s*|\\s+)[^\\s,;]+", "$1=[redacted]")
                .replaceAll("[\\r\\n\\t]+", " ").strip();
        return sanitized.length() <= 200 ? sanitized : sanitized.substring(0, 200);
    }

    private void validateCommand(ApiDtos.CommandRequest request) {
        if (request == null || request.command() == null) throw ApiException.invalid("command 為必填。");
        Set<String> commands = Set.of("START", "PAUSE", "RAISE_ALARM", "CLEAR_ALARM", "SCENARIO", "RESTORE", "RESET");
        if (!commands.contains(request.command())) throw ApiException.invalid("command 格式不正確。");
        if (Set.of("RAISE_ALARM", "CLEAR_ALARM").contains(request.command())) {
            if (request.equipmentCode() == null || request.codes() == null || request.codes().isEmpty() || request.codes().size() > 5) {
                throw ApiException.invalid("警報操作需指定設備與 1 至 5 個代碼。");
            }
            UUID modelId = equipmentRef(request.equipmentCode()).modelId();
            for (String code : request.codes()) validateFaultCode(modelId, code);
        }
        if ("SCENARIO".equals(request.command()) && (request.scenarioId() == null || !request.scenarioId().matches("S(0[1-9]|1[0-2])"))) {
            throw ApiException.invalid("情境代碼需為 S01 至 S12。");
        }
        if (request.equipmentCode() != null && !Set.of("RAISE_ALARM", "CLEAR_ALARM").contains(request.command())) {
            equipmentRef(request.equipmentCode());
        }
    }

    private void updateStatus(UUID equipmentId, ApiDtos.EquipmentSnapshot snapshot, ApiDtos.IndustrialSnapshot envelope) {
        String metrics = json(snapshot.metrics() == null ? Map.of() : snapshot.metrics());
        String level = jdbcTemplate.queryForObject("""
                SELECT CASE WHEN count(*) FILTER (WHERE fc.severity='FAULT') > 0 THEN 'FAULT'
                            WHEN count(*) > 0 THEN 'WARNING' ELSE 'NONE' END
                  FROM fault_events f JOIN fault_codes fc ON fc.id=f.fault_code_id
                 WHERE f.equipment_id=? AND f.status='ACTIVE'
                """, String.class, equipmentId);
        jdbcTemplate.update("""
                INSERT INTO equipment_status(equipment_id,operating_state,alarm_level,metrics,observed_at,received_at,run_id,sequence)
                VALUES (?,?,?,?::jsonb,?,now(),?,?)
                ON CONFLICT (equipment_id) DO UPDATE SET operating_state=EXCLUDED.operating_state,
                    alarm_level=EXCLUDED.alarm_level,metrics=EXCLUDED.metrics,observed_at=EXCLUDED.observed_at,
                    received_at=EXCLUDED.received_at,run_id=EXCLUDED.run_id,sequence=EXCLUDED.sequence
                """, equipmentId, snapshot.operatingState(), level, metrics, Timestamp.from(envelope.observedAt()),
                envelope.runId(), envelope.sequence());

        Timestamp latest = jdbcTemplate.query("SELECT max(sampled_at) FROM equipment_telemetry WHERE equipment_id=?",
                rs -> rs.next() ? rs.getTimestamp(1) : null, equipmentId);
        Instant observed = envelope.observedAt();
        if (latest == null || !latest.toInstant().isAfter(observed.minusSeconds(30))) {
            jdbcTemplate.update("INSERT INTO equipment_telemetry(id,equipment_id,sampled_at,metrics,run_id) VALUES (?,?,?,?::jsonb,?)",
                    UUID.randomUUID(), equipmentId, Timestamp.from(observed), metrics, envelope.runId());
        }
    }

    private EquipmentRef equipmentRef(String code) {
        EquipmentRef equipment = jdbcTemplate.query("""
                SELECT e.id,e.model_id FROM equipment e WHERE e.code=?
                """, rs -> rs.next() ? new EquipmentRef(rs.getObject("id", UUID.class), rs.getObject("model_id", UUID.class)) : null, code);
        if (equipment == null) throw ApiException.invalid("snapshot 含未知設備代碼。");
        return equipment;
    }

    private void validateFaultCode(UUID modelId, String code) {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM fault_codes WHERE model_id=? AND code=?",
                Integer.class, modelId, code);
        if (count == null || count == 0) throw ApiException.invalid("警報代碼不屬於此設備型號。");
    }

    private Map<String, ExistingAlarm> activeAlarms(UUID equipmentId) {
        List<ExistingAlarm> rows = jdbcTemplate.query("""
                SELECT fc.code,f.id,f.occurrence_id FROM fault_events f JOIN fault_codes fc ON fc.id=f.fault_code_id
                 WHERE f.equipment_id=? AND f.status='ACTIVE'
                """, (rs, row) -> new ExistingAlarm(rs.getString("code"), rs.getObject("id", UUID.class),
                rs.getObject("occurrence_id", UUID.class)), equipmentId);
        Map<String, ExistingAlarm> result = new HashMap<>();
        for (ExistingAlarm alarm : rows) result.put(alarm.code(), alarm);
        return result;
    }

    private EquipmentProgress equipmentProgress(UUID equipmentId) {
        return jdbcTemplate.query("SELECT run_id,sequence FROM equipment_status WHERE equipment_id=?",
                rs -> rs.next() ? new EquipmentProgress(rs.getObject("run_id", UUID.class), rs.getLong("sequence")) : null,
                equipmentId);
    }

    private String dataGapEvidence(List<String> gapTypes, EquipmentProgress previous,
                                   RunState current, ApiDtos.IndustrialSnapshot snapshot) {
        Map<String, Object> evidence = new HashMap<>();
        evidence.put("types", gapTypes);
        evidence.put("previousRunId", previous == null ? null : previous.runId());
        evidence.put("currentRunId", snapshot.runId());
        evidence.put("previousEquipmentSequence", previous == null ? null : previous.sequence());
        evidence.put("previousRunSequence", current.lastSequence());
        evidence.put("receivedSequence", snapshot.sequence());
        evidence.put("observedAt", snapshot.observedAt());
        return json(Map.of("dataGap", evidence));
    }

    private void validateSnapshot(ApiDtos.IndustrialSnapshot snapshot) {
        if (snapshot == null || snapshot.eventId() == null || snapshot.runId() == null || snapshot.observedAt() == null
                || snapshot.sequence() < 1 || snapshot.equipment() == null || snapshot.equipment().isEmpty()) {
            throw ApiException.invalid("snapshot 欄位不完整。");
        }
        if (snapshot.observedAt().isAfter(Instant.now().plusSeconds(30))) throw ApiException.invalid("observedAt 時間超出允許範圍。");
        if (snapshot.equipment().stream().map(ApiDtos.EquipmentSnapshot::equipmentCode).distinct().count() != snapshot.equipment().size()) {
            throw ApiException.invalid("snapshot 不可重複包含同一設備。");
        }
    }

    private void validateOperatingState(String value) {
        if (!Set.of("RUNNING", "IDLE", "STOPPED", "MAINTENANCE", "OFFLINE").contains(value)) {
            throw ApiException.invalid("operatingState 格式不正確。");
        }
    }

    private String json(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (JacksonException exception) { throw new IllegalArgumentException("無法序列化事件資料。", exception); }
    }

    private record RunState(UUID runId, long lastSequence) { }
    private record EquipmentProgress(UUID runId, long sequence) { }
    private record EquipmentRef(UUID equipmentId, UUID modelId) { }
    private record ExistingAlarm(String code, UUID id, UUID occurrenceId) { }
}
