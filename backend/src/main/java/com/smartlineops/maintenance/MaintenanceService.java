package com.smartlineops.maintenance;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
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
import com.smartlineops.config.SmartLineOpsProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class MaintenanceService {

    private static final Set<String> INCIDENT_STATES = Set.of("OPEN", "DIAGNOSING", "IN_REPAIR", "RESOLVED", "CLOSED");
    private static final Set<String> CAUSE_STATES = Set.of("CONFIRMED", "UNCONFIRMED");
    private static final Set<String> RECORD_RESULTS = Set.of("RESOLVED", "PARTIAL", "FAILED", "UNKNOWN");
    private static final Set<String> DRAFT_FIELDS = Set.of("equipmentCode", "incidentId", "alarmOccurrenceIds", "causeStatus",
            "confirmedCause", "actionTaken", "result", "startedAt", "finishedAt", "downtimeMinutes", "notes", "feedback");

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final SmartLineOpsProperties properties;
    private final SecureRandom secureRandom = new SecureRandom();

    /** 草稿優先綁案件跨對話延續；無案件時才限定原對話，且只取本人有效草稿。 */
    public ApiDtos.MaintenanceDraftResponse sessionDraft(UUID sessionId, Authentication authentication) {
        UUID owner = userId(authentication.getName());
        verifyChatSessionOwner(sessionId, owner);
        UUID id = jdbcTemplate.query("""
                SELECT d.id
                  FROM maintenance_drafts d
                  JOIN chat_sessions s ON s.id=?
                 WHERE d.user_id=? AND d.origin='CHAT' AND d.state='PENDING' AND d.expires_at>now()
                   AND ((s.incident_id IS NOT NULL AND d.incident_id=s.incident_id)
                        OR (d.incident_id IS NULL AND d.session_id=?))
                 ORDER BY d.updated_at DESC,d.id
                 LIMIT 1
                """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, sessionId, owner, sessionId);
        return id == null ? null : draft(id);
    }

    /** 已排除案件的最後一次正式維修結果可作為結案證據，不能引用其他案件或較舊成功嘗試。 */
    public boolean hasConfirmedRecovery(UUID incidentId) {
        if (incidentId == null) return false;
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM maintenance_incidents i
                  WHERE i.id=? AND i.status='RESOLVED'
                    AND (SELECT r.result FROM maintenance_records r WHERE r.incident_id=i.id
                         ORDER BY r.confirmed_at DESC,r.id DESC LIMIT 1)='RESOLVED')
                """, Boolean.class, incidentId));
    }

    /** 明確自然語言狀態更新仍逐步通過既有領域狀態檢查，整批在同一交易完成。 */
    public ApiDtos.IncidentResponse advanceIncident(UUID id, String target, Authentication authentication) {
        if (!hasRole(authentication, "ENGINEER") && !hasRole(authentication, "ADMIN")) throw ApiException.forbidden("需要工程師權限。");
        if (target == null || !INCIDENT_STATES.contains(target)) throw ApiException.invalid("不支援的維修狀態。");
        return transactionTemplate.execute(tx -> {
            jdbcTemplate.queryForObject("SELECT version FROM maintenance_incidents WHERE id=? FOR UPDATE", Integer.class, id);
            ApiDtos.IncidentResponse current = incident(id);
            if (current.status().equals(target)) return current;
            List<String> order = List.of("OPEN", "DIAGNOSING", "IN_REPAIR", "RESOLVED", "CLOSED");
            if ("CLOSED".equals(current.status())) throw ApiException.conflict("已結案事件不可修改，復發請建立新報修單。");
            if ("RESOLVED".equals(current.status()) && "IN_REPAIR".equals(target)) {
                return patchIncident(id, new IncidentPatch(current.version(), target, null, null, null, null), authentication);
            }
            if (order.indexOf(target) < order.indexOf(current.status())) throw ApiException.conflict("此狀態無法回退。");
            while (!current.status().equals(target)) {
                String next = order.get(order.indexOf(current.status()) + 1);
                current = patchIncident(id, new IncidentPatch(current.version(), next, null, null, null, null), authentication);
            }
            return current;
        });
    }

    public ApiDtos.IncidentResponse createIncident(IncidentCreate request, Authentication authentication) {
        validateEquipment(request.equipmentCode());
        List<UUID> alarms = parseAlarmIds(request.alarmOccurrenceIds());
        validateAlarmIds(request.equipmentCode(), alarms, false);
        UUID actor = userId(authentication.getName());
        UUID incidentId = UUID.randomUUID();
        Instant opened = Instant.now();
        String number = "INC-" + opened.toString().replaceAll("[-:T.Z]", "").substring(0, 8) + "-" + incidentId.toString().substring(0, 8);
        transactionTemplate.executeWithoutResult(status -> {
            UUID equipmentId = equipmentId(request.equipmentCode());
            jdbcTemplate.update("""
                    INSERT INTO maintenance_incidents(id,equipment_id,incident_no,status,opened_at,cause_status,assigned_user_id,version)
                    VALUES (?,?,?,'OPEN',?,'UNCONFIRMED',?,0)
                    """, incidentId, equipmentId, number, Timestamp.from(opened),
                    request.assignedUserId() == null ? actor : enabledUserId(request.assignedUserId()));
            linkIncidentAlarms(incidentId, equipmentId, alarms, opened);
            insertStateActivity(incidentId, actor, null, "OPEN", opened);
            if (!alarms.isEmpty()) {
                jdbcTemplate.update("""
                        INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,occurred_at,payload)
                        VALUES (?,?,?,'ALARM_LINK',?,?::jsonb)
                        """, UUID.randomUUID(), incidentId, actor, Timestamp.from(opened), json(Map.of("occurrenceIds", alarms)));
            }
        });
        return incident(incidentId);
    }

    public ApiDtos.PageResponse<ApiDtos.IncidentResponse> listIncidents(int page, int size, String equipmentCode) {
        validatePage(page, size);
        String where = " WHERE (?::varchar IS NULL OR e.code=?)";
        Long total = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id" + where,
                Long.class, equipmentCode, equipmentCode);
        List<UUID> ids = jdbcTemplate.query("SELECT i.id FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id" + where
                        + " ORDER BY i.opened_at DESC,i.id LIMIT ? OFFSET ?",
                (rs, row) -> rs.getObject(1, UUID.class), equipmentCode, equipmentCode, size, page * size);
        return page(ids.stream().map(this::incident).toList(), page, size, total == null ? 0 : total);
    }

    public ApiDtos.IncidentResponse getIncident(UUID id) { return incident(id); }

    public ApiDtos.PageResponse<ApiDtos.MaintenanceActivityResponse> listActivities(UUID incidentId, int page, int size) {
        validatePage(page, size);
        ensureIncidentExists(incidentId);
        Long total = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_activity WHERE incident_id=?", Long.class, incidentId);
        List<ApiDtos.MaintenanceActivityResponse> items = jdbcTemplate.query("""
                SELECT a.id,a.kind,COALESCE(u.username,a.actor_username_snapshot,'已刪除帳號') AS actor,a.occurred_at,a.payload
                  FROM maintenance_activity a LEFT JOIN app_users u ON u.id=a.actor_user_id
                 WHERE a.incident_id=? ORDER BY a.occurred_at,a.id LIMIT ? OFFSET ?
                """, activityMapper(), incidentId, size, page * size);
        return page(items, page, size, total == null ? 0 : total);
    }

    public ActivitySave createActivity(UUID incidentId, ActivityCreate request, Authentication authentication) {
        if (request == null || request.clientEventId() == null) throw ApiException.invalid("clientEventId 必填。");
        if (request.kind() == null) throw ApiException.invalid("工作紀錄類型必填。");
        if (!Set.of("NOTE", "CHECK_RESULT").contains(request.kind())) throw ApiException.invalid("只允許新增文字紀錄或排查結果。");
        UUID actor = userId(authentication.getName());
        Map<String, Object> payload = canonicalActivityPayload(request.kind(), request.payload(), incidentId);
        return transactionTemplate.execute(status -> {
            String incidentStatus = jdbcTemplate.query("SELECT status FROM maintenance_incidents WHERE id=? FOR UPDATE",
                    rs -> rs.next() ? rs.getString(1) : null, incidentId);
            if (incidentStatus == null) throw ApiException.notFound("找不到指定維修事件。");
            ApiDtos.MaintenanceActivityResponse existing = activityByClientId(incidentId, request.clientEventId());
            if (existing != null) {
                if (!existing.kind().equals(request.kind()) || !existing.payload().equals(payload)) {
                    throw ApiException.conflict("相同 clientEventId 已用於不同的工作紀錄。");
                }
                return new ActivitySave(existing, false);
            }
            if ("CLOSED".equals(incidentStatus)) throw ApiException.conflict("已結案事件不可新增工作紀錄。");
            UUID id = UUID.randomUUID();
            Instant now = Instant.now();
            UUID messageId = payload.containsKey("diagnosisMessageId") ? UUID.fromString(payload.get("diagnosisMessageId").toString()) : null;
            jdbcTemplate.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,message_id,client_event_id,occurred_at,payload)
                    VALUES (?,?,?,?,?,?,?,?::jsonb)
                    """, id, incidentId, actor, request.kind(), messageId, request.clientEventId(), Timestamp.from(now), json(payload));
            return new ActivitySave(activity(id), true);
        });
    }

    public ApiDtos.MaintenanceDraftResponse workspaceDraft(UUID incidentId, Authentication authentication) {
        UUID owner = userId(authentication.getName());
        ensureIncidentExists(incidentId);
        UUID id = jdbcTemplate.query("""
                SELECT id FROM maintenance_drafts
                 WHERE user_id=? AND incident_id=? AND origin='WORKSPACE' AND state='PENDING'
                 ORDER BY updated_at DESC,id LIMIT 1
                """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, owner, incidentId);
        if (id == null) return null;
        return draft(id);
    }

    public ApiDtos.MaintenanceDraftResponse createWorkspaceDraft(UUID incidentId, Authentication authentication) {
        UUID owner = userId(authentication.getName());
        return transactionTemplate.execute(status -> {
            List<WorkspaceIncident> incidents = jdbcTemplate.query("""
                    SELECT i.status,e.code AS equipment_code,i.cause_status,i.confirmed_cause
                      FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id
                     WHERE i.id=? FOR UPDATE
                    """, (rs, row) -> new WorkspaceIncident(rs.getString("status"), rs.getString("equipment_code"),
                    rs.getString("cause_status"), rs.getString("confirmed_cause")), incidentId);
            if (incidents.isEmpty()) throw ApiException.notFound("找不到指定維修事件。");
            WorkspaceIncident incident = incidents.getFirst();
            if ("CLOSED".equals(incident.status())) throw ApiException.conflict("已結案事件不可建立工作草稿。");
            UUID existing = jdbcTemplate.query("""
                    SELECT id FROM maintenance_drafts
                     WHERE user_id=? AND incident_id=? AND origin='WORKSPACE' AND state='PENDING'
                     ORDER BY updated_at DESC,id LIMIT 1
                    """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, owner, incidentId);
            if (existing != null) return draft(existing);
            UUID id = UUID.randomUUID();
            Instant now = Instant.now();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("equipmentCode", incident.equipmentCode());
            payload.put("incidentId", incidentId.toString());
            payload.put("alarmOccurrenceIds", incidentAlarmIds(incidentId).stream().map(UUID::toString).toList());
            payload.put("causeStatus", incident.causeStatus());
            if (incident.confirmedCause() != null) payload.put("confirmedCause", incident.confirmedCause());
            List<String> notes = jdbcTemplate.query("""
                    SELECT payload->>'text'
                      FROM maintenance_activity
                     WHERE incident_id=? AND kind='NOTE' AND jsonb_exists(payload, 'text')
                     ORDER BY occurred_at,id
                    """, (rs, row) -> rs.getString(1), incidentId);
            if (!notes.isEmpty()) payload.put("notes", String.join("\n", notes));
            jdbcTemplate.update("""
                    INSERT INTO maintenance_drafts(id,user_id,incident_id,payload,version,state,expires_at,created_at,updated_at,origin)
                    VALUES (?,?,?,?::jsonb,0,'PENDING','9999-12-31T00:00:00Z',?,?, 'WORKSPACE')
                    """, id, owner, incidentId, json(payload), Timestamp.from(now), Timestamp.from(now));
            return draft(id);
        });
    }

    public ApiDtos.IncidentResponse patchIncident(UUID id, IncidentPatch patch, Authentication authentication) {
        return transactionTemplate.execute(status -> {
            IncidentCurrent current = jdbcTemplate.query("""
                    SELECT i.equipment_id,i.status,i.cause_status,i.confirmed_cause,i.assigned_user_id,i.version,e.code AS equipment_code
                      FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id WHERE i.id=? FOR UPDATE
                    """, rs -> rs.next() ? new IncidentCurrent(rs.getObject("equipment_id", UUID.class), rs.getString("equipment_code"),
                    rs.getString("status"), rs.getString("cause_status"), rs.getString("confirmed_cause"),
                    rs.getObject("assigned_user_id", UUID.class), rs.getInt("version")) : null, id);
            if (current == null) throw ApiException.notFound("找不到指定維修事件。");
            if (patch.version() == null || patch.version() != current.version()) throw ApiException.conflict("事件版本已更新，請重新載入。");
            String nextStatus = patch.status() == null ? current.status() : patch.status();
            String nextCauseStatus = patch.causeStatus() == null ? current.causeStatus() : patch.causeStatus();
            String cause = patch.confirmedCause() == null ? current.confirmedCause() : patch.confirmedCause().trim();
            if ("UNCONFIRMED".equals(nextCauseStatus) && patch.confirmedCause() == null) cause = null;
            validateIncidentTransition(current.status(), nextStatus);
            validateCause(nextCauseStatus, cause);
            UUID assigned = patch.assignedUserId() == null ? current.assignedUserId() : enabledUserId(patch.assignedUserId());
            List<UUID> alarms = patch.alarmOccurrenceIds() == null ? null : parseAlarmIds(patch.alarmOccurrenceIds());
            if (alarms != null) validateAlarmIds(current.equipmentCode(), alarms, true);
            Instant now = Instant.now();
            boolean resetResolvedAt = "RESOLVED".equals(nextStatus)
                    || ("RESOLVED".equals(current.status()) && "IN_REPAIR".equals(nextStatus));
            Timestamp resolvedAt = "RESOLVED".equals(nextStatus) ? Timestamp.from(now) : null;
            Timestamp closedAt = "CLOSED".equals(nextStatus) ? Timestamp.from(now) : null;
            jdbcTemplate.update("""
                    UPDATE maintenance_incidents SET status=?,cause_status=?,confirmed_cause=?,assigned_user_id=?,
                        resolved_at=CASE WHEN ? THEN ? ELSE resolved_at END,
                        closed_at=CASE WHEN ? THEN ? ELSE closed_at END,
                        started_at=CASE WHEN ? THEN COALESCE(started_at,?) ELSE started_at END,version=version+1
                     WHERE id=? AND version=?
                    """, nextStatus, nextCauseStatus, cause, assigned,
                    resetResolvedAt, resolvedAt,
                    "CLOSED".equals(nextStatus), closedAt,
                    "IN_REPAIR".equals(nextStatus) && !"IN_REPAIR".equals(current.status()), Timestamp.from(now),
                    id, current.version());
            if (!current.status().equals(nextStatus)) {
                insertStateActivity(id, userId(authentication.getName()), current.status(), nextStatus, now);
            }
            if (alarms != null) {
                jdbcTemplate.update("DELETE FROM incident_fault_events WHERE incident_id=?", id);
                jdbcTemplate.update("UPDATE fault_events SET incident_id=NULL WHERE incident_id=?", id);
                linkIncidentAlarms(id, current.equipmentId(), alarms, now);
            }
            return incident(id);
        });
    }

    public ApiDtos.PageResponse<ApiDtos.MaintenanceRecordResponse> listRecords(int page, int size, String equipmentCode,
                                                                                UUID incidentId, String result, String causeStatus) {
        validatePage(page, size);
        if (result != null && !RECORD_RESULTS.contains(result)) throw ApiException.invalid("result 格式不正確。");
        if (causeStatus != null && !CAUSE_STATES.contains(causeStatus)) throw ApiException.invalid("causeStatus 格式不正確。");
        String where = " WHERE (?::varchar IS NULL OR e.code=?) AND (?::uuid IS NULL OR r.incident_id=?)"
                + " AND (?::varchar IS NULL OR r.result=?) AND (?::varchar IS NULL OR r.cause_status=?)";
        Object[] params = {equipmentCode, equipmentCode, incidentId, incidentId, result, result, causeStatus, causeStatus};
        Long total = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_records r JOIN equipment e ON e.id=r.equipment_id" + where,
                Long.class, params);
        List<UUID> ids = jdbcTemplate.query("SELECT r.id FROM maintenance_records r JOIN equipment e ON e.id=r.equipment_id" + where
                        + " ORDER BY r.confirmed_at DESC,r.id LIMIT ? OFFSET ?",
                (rs, row) -> rs.getObject(1, UUID.class), append(params, size, page * size));
        return page(ids.stream().map(this::record).toList(), page, size, total == null ? 0 : total);
    }

    public ApiDtos.MaintenanceRecordResponse getRecord(UUID id) { return record(id); }

    public ApiDtos.MaintenanceRecordResponse createRecord(RecordCreate request, String idempotencyKey,
                                                           Authentication authentication) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw ApiException.invalid("Idempotency-Key 必填且不可超過 128 字元。");
        }
        UUID actor = userId(authentication.getName());
        validateRecord(request);
        ApiDtos.MaintenanceRecordResponse existing = findIdempotentRecord(actor, idempotencyKey);
        if (existing != null) {
            ensureSamePayload(existing, request);
            return existing;
        }
        UUID recordId = transactionTemplate.execute(status -> saveRecord(request, actor, idempotencyKey, "INPUT_FORM"));
        return record(recordId);
    }

    public String prepareDraftConfirmation(UUID id, Integer version, Authentication authentication) {
        // 只有草稿所屬使用者能在版本、期限與必填欄位通過檢查後取得高熵確認 token；資料庫只保存雜湊。
        UUID user = userId(authentication.getName());
        DraftPrepareResult prepared = transactionTemplate.execute(status -> {
            DraftFull draft = draftFull(id, user, true);
            if ("CONFIRMED".equals(draft.state())) return new DraftPrepareResult(null, false);
            if (!"PENDING".equals(draft.state())) throw ApiException.conflict("草稿已失效或已取消。");
            if (draft.expiresAt().isBefore(Instant.now())) {
                jdbcTemplate.update("UPDATE maintenance_drafts SET state='EXPIRED',confirmation_hash=NULL WHERE id=? AND state='PENDING'", id);
                return new DraftPrepareResult(null, true);
            }
            if (version == null || version != draft.version()) throw ApiException.conflict("草稿版本已更新，請重新載入。");
            Map<String, Object> payload = readMap(draft.payload());
            List<String> missing = missingFields(payload);
            if (!missing.isEmpty()) throw ApiException.invalid("草稿尚缺少必填欄位：" + String.join("、", missing));
            byte[] tokenBytes = new byte[32];
            secureRandom.nextBytes(tokenBytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
            jdbcTemplate.update("UPDATE maintenance_drafts SET confirmation_hash=? WHERE id=? AND user_id=? AND version=? AND state='PENDING'",
                    hashToken(token), id, user, version);
            return new DraftPrepareResult(token, false);
        });
        if (prepared.expired()) throw ApiException.conflict("草稿已過期，請重新整理對話。");
        return prepared.token();
    }

    public ApiDtos.MaintenanceRecordResponse createDraftRecordFromMcp(UUID draftId, int version, String confirmationToken) {
        // MCP 寫入必須先由使用者取得一次性確認 token；交易內再次檢查版本、期限與草稿所屬使用者。
        UUID recordId = transactionTemplate.execute(status -> {
            DraftFull draft = draftFull(draftId, null, true);
            if ("CONFIRMED".equals(draft.state())) throw ApiException.forbidden("草稿確認 token 已使用。");
            verifyDraftConfirmation(draft, version, confirmationToken);
            if (draft.recordId() != null) return draft.recordId();
            Map<String, Object> payload = readMap(draft.payload());
            List<String> missing = missingFields(payload);
            if (!missing.isEmpty()) throw ApiException.invalid("草稿尚缺少必填欄位。");
            RecordCreate request = recordFromPayload(payload);
            validateRecord(request);
            UUID id = saveRecord(request, draft.userId(), "draft:" + draftId, "CHAT");
            jdbcTemplate.update("UPDATE maintenance_drafts SET record_id=? WHERE id=? AND state='PENDING' AND version=?",
                    id, draftId, version);
            return id;
        });
        return record(recordId);
    }

    public UUID completeDraftFeedbackFromMcp(UUID draftId, int version, String confirmationToken) {
        // 紀錄與回饋共用草稿確認 token，且與狀態切換一起提交，避免重送造成重複寫入。
        return transactionTemplate.execute(status -> {
            DraftFull draft = draftFull(draftId, null, true);
            if ("CONFIRMED".equals(draft.state())) throw ApiException.forbidden("草稿確認 token 已使用。");
            verifyDraftConfirmation(draft, version, confirmationToken);
            if (draft.recordId() == null) throw ApiException.conflict("維修紀錄尚未建立。");
            Map<String, Object> payload = readMap(draft.payload());
            Object feedbackValue = payload.get("feedback");
            UUID feedbackId = null;
            if (feedbackValue instanceof Map<?, ?> feedback && (feedback.get("helpful") != null || nonBlank(text(feedback.get("comment"))))) {
                feedbackId = feedbackIdForDraft(draft);
                if (feedbackId == null) {
                    UUID incident = UUID.fromString(text(payload.get("incidentId")));
                    insertFeedback(null, draft.recordId(), incident,
                            feedback.get("helpful") instanceof Boolean value ? value : null,
                            text(feedback.get("comment")), draft.userId());
                    feedbackId = feedbackIdForDraft(draft);
                }
            }
            jdbcTemplate.update("UPDATE maintenance_drafts SET state='CONFIRMED',confirmation_hash=NULL WHERE id=? AND state='PENDING' AND version=?",
                    draftId, version);
            return feedbackId;
        });
    }

    public ApiDtos.MaintenanceRecordResponse confirmedDraftRecord(UUID draftId, Authentication authentication) {
        UUID user = userId(authentication.getName());
        UUID recordId = jdbcTemplate.query("SELECT record_id FROM maintenance_drafts WHERE id=? AND user_id=? AND state='CONFIRMED'",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, draftId, user);
        if (recordId == null) throw ApiException.notFound("找不到已確認的維修草稿。");
        return record(recordId);
    }

    public ApiDtos.FeedbackResponse createFeedback(FeedbackCreate request, Authentication authentication) {
        if (request == null || (request.messageId() == null && request.recordId() == null && request.incidentId() == null)) {
            throw ApiException.invalid("回饋至少需要一個有效關聯。");
        }
        if (request.comment() != null && request.comment().length() > 2000) throw ApiException.invalid("comment 不可超過 2,000 字元。");
        UUID actor = userId(authentication.getName());
        validateFeedbackLinks(request, authentication);
        UUID id = UUID.randomUUID();
        Instant confirmedAt = Instant.now();
        jdbcTemplate.update("""
                INSERT INTO diagnosis_feedback(id,message_id,maintenance_record_id,incident_id,helpful,comment,submitted_by,confirmed_at,synthetic)
                VALUES (?,?,?,?,?,?,?,?,false)
                """, id, request.messageId(), request.recordId(), request.incidentId(), request.helpful(), request.comment(),
                actor, Timestamp.from(confirmedAt));
        return new ApiDtos.FeedbackResponse(id, confirmedAt);
    }

    private UUID saveRecord(RecordCreate request, UUID actor, String idempotencyKey, String source) {
        UUID equipment = equipmentId(request.equipmentCode());
        verifyIncidentEquipment(request.incidentId(), equipment);
        List<UUID> alarmIds = parseAlarmIds(request.alarmOccurrenceIds());
        validateAlarmIds(request.equipmentCode(), alarmIds, true);
        UUID id = UUID.randomUUID();
        String number = "MR-" + Instant.now().toString().replaceAll("[-:T.Z]", "").substring(0, 8)
                + "-" + id.toString().substring(0, 8);
        String action = request.notes() == null || request.notes().isBlank() ? request.actionTaken().trim()
                : request.actionTaken().trim() + "\n\n備註：" + request.notes().trim();
        Instant confirmed = Instant.now();
        jdbcTemplate.update("""
                INSERT INTO maintenance_records(id,record_no,incident_id,equipment_id,cause_status,confirmed_cause,
                    action_taken,result,started_at,finished_at,downtime_minutes,created_by,confirmed_at,source,idempotency_key,synthetic)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,false)
                """, id, number, request.incidentId(), equipment, request.causeStatus(), nullableCause(request.causeStatus(), request.confirmedCause()),
                action, request.result(), timestamp(request.startedAt()), timestamp(request.finishedAt()), request.downtimeMinutes(),
                actor, Timestamp.from(confirmed), source, idempotencyKey);
        for (UUID alarmId : alarmIds) {
            UUID eventId = faultEventId(alarmId);
            jdbcTemplate.update("INSERT INTO maintenance_record_fault_events(maintenance_record_id,fault_event_id) VALUES (?,?)",
                    id, eventId);
            attachAlarmToIncident(request.incidentId(), alarmId, confirmed);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("recordId", id.toString());
        payload.put("result", request.result());
        payload.put("actionTaken", request.actionTaken().trim());
        jdbcTemplate.update("""
                INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,occurred_at,payload)
                VALUES (?,?,?,'RECORD_CONFIRMED',?,?::jsonb)
                """, UUID.randomUUID(), request.incidentId(), actor, Timestamp.from(confirmed), json(payload));
        if ("INPUT_FORM".equals(source) && request.feedback() != null
                && (request.feedback().helpful() != null || nonBlank(request.feedback().comment()))) {
            insertFeedback(null, id, request.incidentId(), request.feedback().helpful(), request.feedback().comment(), actor);
        }
        return id;
    }

    private DraftFull draftFull(UUID id, UUID owner, boolean lock) {
        String sql = "SELECT id,user_id,version,state,expires_at,payload,confirmation_hash,record_id FROM maintenance_drafts WHERE id=?"
                + (owner == null ? "" : " AND user_id=?") + (lock ? " FOR UPDATE" : "");
        DraftFull draft = owner == null
                ? jdbcTemplate.query(sql, rs -> rs.next() ? draftFullRow(rs) : null, id)
                : jdbcTemplate.query(sql, rs -> rs.next() ? draftFullRow(rs) : null, id, owner);
        if (draft == null) throw ApiException.notFound(owner == null ? "找不到維修草稿。" : "找不到此使用者的維修草稿。");
        return draft;
    }

    private DraftFull draftFullRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new DraftFull(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getInt("version"),
                rs.getString("state"), rs.getTimestamp("expires_at").toInstant(), rs.getString("payload"),
                rs.getString("confirmation_hash"), rs.getObject("record_id", UUID.class));
    }

    private void verifyDraftConfirmation(DraftFull draft, int version, String token) {
        if (!"PENDING".equals(draft.state()) || draft.version() != version) throw ApiException.conflict("草稿已失效或版本已更新。");
        if (draft.expiresAt().isBefore(Instant.now())) throw ApiException.conflict("草稿已過期。");
        if (token == null || draft.confirmationHash() == null) throw ApiException.forbidden("草稿確認 token 無效或已使用。");
        byte[] expected = draft.confirmationHash().getBytes(StandardCharsets.US_ASCII);
        byte[] provided = hashToken(token).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, provided)) throw ApiException.forbidden("草稿確認 token 無效或已使用。");
    }

    private UUID feedbackIdForDraft(DraftFull draft) {
        return jdbcTemplate.query("SELECT id FROM diagnosis_feedback WHERE maintenance_record_id=? ORDER BY confirmed_at DESC LIMIT 1",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, draft.recordId());
    }

    private RecordCreate recordFromPayload(Map<String, Object> payload) {
        Map<String, Object> feedbackMap = payload.get("feedback") instanceof Map<?, ?> ? readMap(json(payload.get("feedback"))) : Map.of();
        FeedbackInput feedback = feedbackMap.isEmpty() ? null : new FeedbackInput(
                feedbackMap.get("helpful") instanceof Boolean value ? value : null, text(feedbackMap.get("comment")));
        List<String> alarmIds = payload.get("alarmOccurrenceIds") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList() : List.of();
        return new RecordCreate(text(payload.get("equipmentCode")), UUID.fromString(text(payload.get("incidentId"))), alarmIds,
                text(payload.get("causeStatus")), text(payload.get("confirmedCause")), text(payload.get("actionTaken")),
                text(payload.get("result")), parsePayloadInstant(payload.get("startedAt")), parsePayloadInstant(payload.get("finishedAt")),
                payload.get("downtimeMinutes") instanceof Number number ? number.intValue() : null,
                text(payload.get("notes")), feedback);
    }

    private String hashToken(String token) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException("無法建立草稿確認雜湊。", exception); }
    }

    private Instant parsePayloadInstant(Object value) {
        if (value == null || value.toString().isBlank()) return null;
        try { return Instant.parse(value.toString()); } catch (Exception exception) { throw ApiException.invalid("維修起訖時間格式錯誤。"); }
    }

    private String text(Object value) { return value == null ? null : value.toString(); }

    public ApiDtos.MaintenanceDraftResponse createDraft(UUID sessionId, Map<String, Object> payload, Authentication authentication) {
        return saveChatDraft(sessionId, null, payload, authentication);
    }

    /**
     * 對話草稿以案件為唯一承接點；同案件跨對話更新同一草稿，並以案件列鎖避免並行重複建稿。
     */
    public ApiDtos.MaintenanceDraftResponse saveChatDraft(UUID sessionId, UUID incidentId, Map<String, Object> changes,
                                                          Authentication authentication) {
        UUID user = userId(authentication.getName());
        if (sessionId != null) verifyChatSessionOwner(sessionId, user);
        validateDraftPayload(changes, true);
        Map<String,Object> patch = new LinkedHashMap<>(changes);
        if (incidentId != null) patch.put("incidentId", incidentId.toString());
        UUID canonicalIncident = incidentId != null ? incidentId : parseUuid(patch.get("incidentId"));
        if (canonicalIncident != null) {
            UUID expectedEquipment = equipmentId(text(patch.get("equipmentCode")));
            verifyIncidentEquipment(canonicalIncident, expectedEquipment);
        }
        return transactionTemplate.execute(status -> {
            if (canonicalIncident != null) {
                Integer found = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_incidents WHERE id=?", Integer.class, canonicalIncident);
                if (found == null || found == 0) throw ApiException.notFound("找不到指定維修事件。");
                jdbcTemplate.queryForObject("SELECT id FROM maintenance_incidents WHERE id=? FOR UPDATE", UUID.class, canonicalIncident);
                String incidentStatus = jdbcTemplate.queryForObject("SELECT status FROM maintenance_incidents WHERE id=?", String.class, canonicalIncident);
                if ("CLOSED".equals(incidentStatus)) throw ApiException.conflict("已結案報修單不可再修改，請建立新的報修單。");
            } else if (sessionId != null) {
                jdbcTemplate.queryForObject("SELECT id FROM chat_sessions WHERE id=? FOR UPDATE", UUID.class, sessionId);
            }

            UUID existingId = jdbcTemplate.query("""
                    SELECT id FROM maintenance_drafts
                     WHERE user_id=? AND origin='CHAT' AND state='PENDING' AND expires_at>now()
                       AND ((?::uuid IS NOT NULL AND incident_id=?)
                            OR (session_id=? AND (incident_id IS NULL OR incident_id=?)))
                     ORDER BY updated_at DESC,id LIMIT 1 FOR UPDATE
                    """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null,
                    user, canonicalIncident, canonicalIncident, sessionId, canonicalIncident);
            Instant now = Instant.now();
            Instant expires = now.plus(properties.getMaintenance().getDraftExpiryMinutes(), ChronoUnit.MINUTES);
            if (existingId == null) {
                Map<String,Object> payload = new LinkedHashMap<>(patch);
                if (canonicalIncident != null) payload.put("incidentId", canonicalIncident.toString());
                validateDraftPayload(payload, false);
                UUID id = UUID.randomUUID();
                jdbcTemplate.update("""
                        INSERT INTO maintenance_drafts(id,user_id,session_id,incident_id,payload,version,state,expires_at,created_at,updated_at)
                        VALUES (?,?,?,?,?::jsonb,0,'PENDING',?,?,?)
                        """, id, user, sessionId, canonicalIncident, json(payload), Timestamp.from(expires), Timestamp.from(now), Timestamp.from(now));
                synchronizeIncidentCause(canonicalIncident, payload);
                return draft(id);
            }

            DraftCurrent current = draftCurrent(existingId, user, false);
            Map<String,Object> payload = new LinkedHashMap<>(readMap(current.payload()));
            payload.putAll(patch);
            if (canonicalIncident != null) payload.put("incidentId", canonicalIncident.toString());
            validateDraftPayload(payload, false);
            UUID linkedIncident = parseUuid(payload.get("incidentId"));
            if (linkedIncident != null) verifyIncidentEquipment(linkedIncident, equipmentId(text(payload.get("equipmentCode"))));
            jdbcTemplate.update("""
                    UPDATE maintenance_drafts
                       SET session_id=COALESCE(?,session_id),incident_id=?,payload=?::jsonb,version=version+1,
                           expires_at=?,updated_at=?
                     WHERE id=? AND user_id=? AND state='PENDING'
                    """, sessionId, linkedIncident, json(payload), Timestamp.from(expires), Timestamp.from(now), existingId, user);
            synchronizeIncidentCause(linkedIncident, payload);
            return draft(existingId);
        });
    }

    /** 使用者自然語言確認的原因同步回報修案件；未確認假設不會寫成已確認原因。 */
    private void synchronizeIncidentCause(UUID incidentId, Map<String,Object> payload) {
        if (incidentId == null || (!payload.containsKey("causeStatus") && !payload.containsKey("confirmedCause"))) return;
        List<IncidentCause> currentRows = jdbcTemplate.query("""
                SELECT status,cause_status,confirmed_cause FROM maintenance_incidents WHERE id=?
                """, (rs,row) -> new IncidentCause(rs.getString(1),rs.getString(2),rs.getString(3)), incidentId);
        if (currentRows.isEmpty()) throw ApiException.notFound("找不到指定維修事件。");
        IncidentCause current = currentRows.getFirst();
        if ("CLOSED".equals(current.status())) throw ApiException.conflict("已結案報修單不可再修改。");
        String causeStatus = payload.containsKey("causeStatus") ? text(payload.get("causeStatus"))
                : payload.containsKey("confirmedCause") ? "CONFIRMED" : current.causeStatus();
        String cause = payload.containsKey("confirmedCause") ? text(payload.get("confirmedCause")) : current.confirmedCause();
        if ("UNCONFIRMED".equals(causeStatus) && !payload.containsKey("confirmedCause")) cause = null;
        validateCause(causeStatus, cause);
        if (!java.util.Objects.equals(causeStatus,current.causeStatus()) || !java.util.Objects.equals(cause,current.confirmedCause())) {
            jdbcTemplate.update("UPDATE maintenance_incidents SET cause_status=?,confirmed_cause=?,version=version+1 WHERE id=?",
                    causeStatus, "CONFIRMED".equals(causeStatus) ? cause.trim() : null, incidentId);
        }
    }

    public ApiDtos.MaintenanceDraftResponse patchDraft(UUID id, int version, Map<String, Object> changes,
                                                        Authentication authentication) {
        UUID user = userId(authentication.getName());
        return transactionTemplate.execute(status -> {
            DraftCurrent current = draftCurrent(id, user, true);
            if (!"PENDING".equals(current.state()) || current.expiresAt().isBefore(Instant.now())) throw ApiException.conflict("草稿已失效或已完成。");
            if (current.version() != version) throw ApiException.conflict("草稿版本已更新，請重新載入。");
            validateDraftPayload(changes, true);
            Map<String, Object> merged = new LinkedHashMap<>(readMap(current.payload()));
            merged.putAll(changes);
            validateDraftPayload(merged, false);
            UUID linkedIncident = parseUuid(merged.get("incidentId"));
            if (linkedIncident != null) verifyIncidentEquipment(linkedIncident, equipmentId(text(merged.get("equipmentCode"))));
            Instant now = Instant.now();
            Instant expires = "WORKSPACE".equals(current.origin()) ? current.expiresAt()
                    : now.plus(properties.getMaintenance().getDraftExpiryMinutes(), ChronoUnit.MINUTES);
            int changed = jdbcTemplate.update("""
                    UPDATE maintenance_drafts
                       SET payload=?::jsonb,incident_id=?,version=version+1,expires_at=?,updated_at=?
                     WHERE id=? AND user_id=? AND version=? AND state='PENDING'
                    """, json(merged), linkedIncident, Timestamp.from(expires), Timestamp.from(now), id, user, version);
            if (changed != 1) throw ApiException.conflict("草稿版本已更新，請重新載入。");
            return draft(id);
        });
    }

    public void deleteDraft(UUID id, Authentication authentication) {
        UUID user = userId(authentication.getName());
        int updated = jdbcTemplate.update("UPDATE maintenance_drafts SET state='CANCELLED',confirmation_hash=NULL WHERE id=? AND user_id=? AND state='PENDING'",
                id, user);
        if (updated == 0) {
            Integer exists = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_drafts WHERE id=? AND user_id=?", Integer.class, id, user);
            if (exists == null || exists == 0) throw ApiException.notFound("找不到此使用者的維修草稿。");
            throw ApiException.conflict("草稿已失效或已完成。");
        }
    }

    public ApiDtos.MaintenanceDraftResponse draft(UUID id) {
        List<ApiDtos.MaintenanceDraftResponse> rows = jdbcTemplate.query("""
                SELECT id,version,state,payload,expires_at FROM maintenance_drafts WHERE id=?
                """, (rs, row) -> {
            Map<String, Object> payload = readMap(rs.getString("payload"));
            return new ApiDtos.MaintenanceDraftResponse(rs.getObject("id", UUID.class), rs.getInt("version"),
                    rs.getString("state"), payload, missingFields(payload), rs.getTimestamp("expires_at").toInstant());
        }, id);
        if (rows.isEmpty()) throw ApiException.notFound("找不到維修草稿。");
        return rows.getFirst();
    }

    private ApiDtos.IncidentResponse incident(UUID id) {
        List<ApiDtos.IncidentResponse> rows = jdbcTemplate.query("""
                SELECT i.id,i.incident_no,e.code AS equipment_code,i.status,i.version,i.cause_status,i.confirmed_cause,
                       i.opened_at,i.resolved_at,i.closed_at,i.started_at FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id WHERE i.id=?
                """, (rs, row) -> new ApiDtos.IncidentResponse(rs.getObject("id", UUID.class), rs.getString("incident_no"),
                rs.getString("equipment_code"), rs.getString("status"), rs.getInt("version"), incidentAlarmIds(id),
                rs.getString("cause_status"), rs.getString("confirmed_cause"), instant(rs, "opened_at"), instant(rs, "resolved_at"),
                instant(rs, "closed_at"), instant(rs, "started_at")), id);
        if (rows.isEmpty()) throw ApiException.notFound("找不到指定維修事件。");
        return rows.getFirst();
    }

    private ApiDtos.MaintenanceRecordResponse record(UUID id) {
        List<ApiDtos.MaintenanceRecordResponse> rows = jdbcTemplate.query("""
                SELECT r.id,r.record_no,r.incident_id,e.code AS equipment_code,r.cause_status,r.confirmed_cause,r.action_taken,
                       r.result,r.started_at,r.finished_at,r.downtime_minutes,r.confirmed_at
                  FROM maintenance_records r JOIN equipment e ON e.id=r.equipment_id WHERE r.id=?
                """, (rs, row) -> new ApiDtos.MaintenanceRecordResponse(rs.getObject("id", UUID.class),rs.getString("record_no"),
                rs.getObject("incident_id", UUID.class),rs.getString("equipment_code"),rs.getString("cause_status"),
                rs.getString("confirmed_cause"),actionTaken(rs.getString("action_taken")),rs.getString("result"),instant(rs,"started_at"),
                instant(rs,"finished_at"),(Integer) rs.getObject("downtime_minutes"),instant(rs,"confirmed_at"),recordAlarmIds(id),
                notes(rs.getString("action_taken"))), id);
        if (rows.isEmpty()) throw ApiException.notFound("找不到指定維修紀錄。");
        return rows.getFirst();
    }

    private ApiDtos.MaintenanceRecordResponse findIdempotentRecord(UUID actor, String key) {
        UUID id = jdbcTemplate.query("SELECT id FROM maintenance_records WHERE created_by=? AND idempotency_key=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, actor, key);
        return id == null ? null : record(id);
    }

    private void ensureSamePayload(ApiDtos.MaintenanceRecordResponse existing, RecordCreate request) {
        List<UUID> requestedIds = parseAlarmIds(request.alarmOccurrenceIds()).stream().sorted().toList();
        if (!existing.equipmentCode().equals(request.equipmentCode()) || !existing.incidentId().equals(request.incidentId())
                || !existing.causeStatus().equals(request.causeStatus()) || !existing.result().equals(request.result())
                || !existing.actionTaken().equals(request.actionTaken().trim())
                || !java.util.Objects.equals(existing.notes(), request.notes() == null ? null : request.notes().trim())
                || !java.util.Objects.equals(existing.confirmedCause(), "CONFIRMED".equals(request.causeStatus()) && request.confirmedCause() != null
                        ? request.confirmedCause().trim() : null)
                || !java.util.Objects.equals(existing.startedAt(), request.startedAt())
                || !java.util.Objects.equals(existing.finishedAt(), request.finishedAt())
                || !java.util.Objects.equals(existing.downtimeMinutes(), request.downtimeMinutes())
                || !existing.alarmOccurrenceIds().stream().sorted().toList().equals(requestedIds)) {
            throw ApiException.conflict("相同 Idempotency-Key 已用於不同的維修內容。");
        }
    }

    private void validateRecord(RecordCreate request) {
        if (request == null) throw ApiException.invalid("維修紀錄內容不可為空。");
        validateEquipment(request.equipmentCode());
        if (request.incidentId() == null) throw ApiException.invalid("incidentId 為必填。");
        validateCause(request.causeStatus(), request.confirmedCause());
        if (request.actionTaken() == null || request.actionTaken().isBlank() || request.actionTaken().length() > 10000) {
            throw ApiException.invalid("actionTaken 必填且不可超過 10,000 字元。");
        }
        if (request.result() == null || !RECORD_RESULTS.contains(request.result())) throw ApiException.invalid("result 格式不正確。");
        if (request.downtimeMinutes() != null && request.downtimeMinutes() < 0) throw ApiException.invalid("downtimeMinutes 不可為負數。");
        if (request.startedAt() != null && request.finishedAt() != null && request.finishedAt().isBefore(request.startedAt())) {
            throw ApiException.invalid("finishedAt 不可早於 startedAt。");
        }
        parseAlarmIds(request.alarmOccurrenceIds());
        if (request.notes() != null && request.notes().length() > 4000) throw ApiException.invalid("notes 不可超過 4,000 字元。");
    }

    private void validateIncidentTransition(String current, String next) {
        if (next == null || !INCIDENT_STATES.contains(next)) throw ApiException.invalid("incident status 格式不正確。");
        boolean allowed = switch (current) {
            case "OPEN" -> Set.of("OPEN", "DIAGNOSING").contains(next);
            case "DIAGNOSING" -> Set.of("DIAGNOSING", "IN_REPAIR").contains(next);
            case "IN_REPAIR" -> Set.of("IN_REPAIR", "RESOLVED").contains(next);
            case "RESOLVED" -> Set.of("RESOLVED", "IN_REPAIR", "CLOSED").contains(next);
            case "CLOSED" -> "CLOSED".equals(next);
            default -> false;
        };
        if (!allowed) throw ApiException.conflict("不允許此事件狀態轉移。");
    }

    private void validateCause(String status, String cause) {
        if (status == null || !CAUSE_STATES.contains(status)) throw ApiException.invalid("causeStatus 格式不正確。");
        if ("CONFIRMED".equals(status) && (cause == null || cause.isBlank())) throw ApiException.invalid("CONFIRMED 原因必填。");
        if (cause != null && cause.length() > 4000) throw ApiException.invalid("confirmedCause 不可超過 4,000 字元。");
    }

    private void validateDraftPayload(Map<String, Object> payload, boolean patch) {
        if (payload == null) throw ApiException.invalid("payload 不可為空。");
        for (String key : payload.keySet()) if (!DRAFT_FIELDS.contains(key)) throw ApiException.invalid("草稿欄位不允許：" + key);
        Object equipment = payload.get("equipmentCode");
        if (equipment != null) validateEquipment(equipment.toString());
        Object causeState = payload.get("causeStatus");
        if (causeState != null) {
            String cause = payload.get("confirmedCause") == null ? null : payload.get("confirmedCause").toString();
            validateCause(causeState.toString(), cause);
        }
        Object result = payload.get("result");
        if (result != null && !RECORD_RESULTS.contains(result.toString())) throw ApiException.invalid("result 格式不正確。");
        Object action = payload.get("actionTaken");
        if (action != null && (action.toString().length() > 10000)) throw ApiException.invalid("actionTaken 不可超過 10,000 字元。");
        Object alarms = payload.get("alarmOccurrenceIds");
        if (alarms != null && !(alarms instanceof List<?>)) throw ApiException.invalid("alarmOccurrenceIds 必須是陣列。");
        Object feedbackValue = payload.get("feedback");
        if (feedbackValue != null) {
            if (!(feedbackValue instanceof Map<?, ?> feedback)) throw ApiException.invalid("feedback 格式不正確。");
            for (Object key : feedback.keySet()) if (!Set.of("helpful", "comment").contains(key)) throw ApiException.invalid("feedback 欄位不允許。");
            if (feedback.get("helpful") != null && !(feedback.get("helpful") instanceof Boolean)) throw ApiException.invalid("feedback.helpful 必須為 boolean。");
            if (feedback.get("comment") != null && feedback.get("comment").toString().length() > 2000) throw ApiException.invalid("feedback.comment 不可超過 2,000 字元。");
        }
    }

    private UUID parseUuid(Object value) {
        if (value == null || value.toString().isBlank()) return null;
        try { return UUID.fromString(value.toString()); }
        catch (Exception exception) { throw ApiException.invalid("incidentId 必須由系統確認有效的報修事件。"); }
    }

    private List<String> missingFields(Map<String, Object> payload) {
        List<String> missing = new ArrayList<>();
        for (String field : List.of("equipmentCode", "incidentId", "causeStatus", "actionTaken", "result")) {
            Object value = payload.get(field);
            if (value == null || value.toString().isBlank()) missing.add(field);
        }
        if ("CONFIRMED".equals(payload.get("causeStatus")) && (payload.get("confirmedCause") == null
                || payload.get("confirmedCause").toString().isBlank())) missing.add("confirmedCause");
        return missing;
    }

    private List<UUID> parseAlarmIds(List<String> input) {
        if (input == null) return List.of();
        if (input.size() > 50) throw ApiException.invalid("alarmOccurrenceIds 不可超過 50 個。");
        try {
            List<UUID> ids = input.stream().map(UUID::fromString).distinct().toList();
            return ids;
        } catch (Exception exception) { throw ApiException.invalid("alarmOccurrenceIds 必須是 UUID。"); }
    }

    private void validateAlarmIds(String equipmentCode, List<UUID> occurrenceIds, boolean allowHistorical) {
        UUID equipment = equipmentId(equipmentCode);
        for (UUID occurrence : occurrenceIds) {
            List<String> rows = jdbcTemplate.query("SELECT status FROM fault_events WHERE equipment_id=? AND occurrence_id=?",
                    (rs, row) -> rs.getString(1), equipment, occurrence);
            if (rows.isEmpty() || (!allowHistorical && !"ACTIVE".equals(rows.getFirst()))) {
                throw ApiException.invalid("警報 occurrence 不存在、設備不符或狀態不允許。");
            }
        }
    }

    private void linkIncidentAlarms(UUID incidentId, UUID equipmentId, List<UUID> occurrences, Instant linkedAt) {
        for (UUID occurrence : occurrences) {
            UUID eventId = faultEventId(occurrence);
            UUID existingIncident = jdbcTemplate.query("SELECT incident_id FROM fault_events WHERE id=?",
                    rs -> rs.next() ? rs.getObject(1, UUID.class) : null, eventId);
            if (existingIncident != null && !existingIncident.equals(incidentId)) throw ApiException.conflict("警報已關聯至其他事件。");
            jdbcTemplate.update("INSERT INTO incident_fault_events(incident_id,fault_event_id,linked_at) VALUES (?,?,?) ON CONFLICT DO NOTHING",
                    incidentId, eventId, Timestamp.from(linkedAt));
            jdbcTemplate.update("UPDATE fault_events SET incident_id=? WHERE id=? AND incident_id IS NULL", incidentId, eventId);
        }
    }

    private void attachAlarmToIncident(UUID incidentId, UUID occurrenceId, Instant linkedAt) {
        UUID eventId = faultEventId(occurrenceId);
        linkIncidentAlarms(incidentId, null, List.of(occurrenceId), linkedAt);
    }

    private UUID faultEventId(UUID occurrenceId) {
        UUID id = jdbcTemplate.query("SELECT id FROM fault_events WHERE occurrence_id=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, occurrenceId);
        if (id == null) throw ApiException.invalid("找不到警報 occurrence。");
        return id;
    }

    private List<UUID> incidentAlarmIds(UUID id) {
        return jdbcTemplate.query("SELECT f.occurrence_id FROM incident_fault_events l JOIN fault_events f ON f.id=l.fault_event_id WHERE l.incident_id=? ORDER BY f.raised_at",
                (rs, row) -> rs.getObject(1, UUID.class), id);
    }

    private List<UUID> recordAlarmIds(UUID id) {
        return jdbcTemplate.query("SELECT f.occurrence_id FROM maintenance_record_fault_events l JOIN fault_events f ON f.id=l.fault_event_id WHERE l.maintenance_record_id=? ORDER BY f.raised_at",
                (rs, row) -> rs.getObject(1, UUID.class), id);
    }

    private void verifyIncidentEquipment(UUID incidentId, UUID equipmentId) {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_incidents WHERE id=? AND equipment_id=?",
                Integer.class, incidentId, equipmentId);
        if (count == null || count == 0) throw ApiException.invalid("維修事件不存在或設備不符。");
    }

    private void validateEquipment(String code) { equipmentId(code); }
    private UUID equipmentId(String code) {
        if (code == null || code.isBlank()) throw ApiException.invalid("equipmentCode 為必填。");
        UUID id = jdbcTemplate.query("SELECT id FROM equipment WHERE code=?", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, code);
        if (id == null) throw ApiException.notFound("找不到指定設備。");
        return id;
    }

    private UUID enabledUserId(UUID id) {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM app_users WHERE id=? AND enabled=true", Integer.class, id);
        if (count == null || count == 0) throw ApiException.invalid("assignedUserId 不存在或已停用。");
        return id;
    }

    private UUID userId(String username) {
        UUID id = jdbcTemplate.query("SELECT id FROM app_users WHERE username=? AND enabled=true",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, username);
        if (id == null) throw ApiException.notFound("找不到登入使用者。");
        return id;
    }

    private void verifyChatSessionOwner(UUID sessionId, UUID userId) {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM chat_sessions WHERE id=? AND user_id=?", Integer.class, sessionId, userId);
        if (count == null || count == 0) throw ApiException.notFound("找不到此使用者的對話。");
    }

    private void validateFeedbackLinks(FeedbackCreate request, Authentication authentication) {
        if (request.messageId() != null) {
            Integer count = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM chat_messages m JOIN chat_sessions s ON s.id=m.session_id
                    WHERE m.id=? AND (s.user_id=? OR ?)
                    """, Integer.class, request.messageId(), userId(authentication.getName()), hasRole(authentication, "ADMIN"));
            if (count == null || count == 0) throw ApiException.notFound("找不到可回饋的對話訊息。");
        }
        if (request.recordId() != null && jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_records WHERE id=?", Integer.class, request.recordId()) == 0) {
            throw ApiException.notFound("找不到可回饋的維修紀錄。");
        }
        if (request.incidentId() != null && jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_incidents WHERE id=?", Integer.class, request.incidentId()) == 0) {
            throw ApiException.notFound("找不到可回饋的維修事件。");
        }
    }

    private void insertFeedback(UUID messageId, UUID recordId, UUID incidentId, Boolean helpful, String comment, UUID actor) {
        jdbcTemplate.update("""
                INSERT INTO diagnosis_feedback(id,message_id,maintenance_record_id,incident_id,helpful,comment,submitted_by,confirmed_at,synthetic)
                VALUES (?,?,?,?,?,?,?,?,false)
                """, UUID.randomUUID(), messageId, recordId, incidentId, helpful, comment, actor, Timestamp.from(Instant.now()));
    }

    private DraftCurrent draftCurrent(UUID id, UUID owner, boolean lock) {
        String sql = "SELECT version,state,expires_at,payload,origin FROM maintenance_drafts WHERE id=? AND user_id=?" + (lock ? " FOR UPDATE" : "");
        DraftCurrent row = jdbcTemplate.query(sql, rs -> rs.next() ? new DraftCurrent(rs.getInt("version"), rs.getString("state"),
                rs.getTimestamp("expires_at").toInstant(), rs.getString("payload"), rs.getString("origin")) : null, id, owner);
        if (row == null) throw ApiException.notFound("找不到此使用者的維修草稿。");
        return row;
    }

    private Map<String, Object> readMap(String json) {
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception exception) { return Map.of(); }
    }

    private Map<String, Object> canonicalActivityPayload(String kind, Map<String, Object> input, UUID incidentId) {
        if (input == null) throw ApiException.invalid("payload 不可為空。");
        Map<String, Object> payload = new LinkedHashMap<>();
        if ("NOTE".equals(kind)) {
            if (!Set.of("text", "source").containsAll(input.keySet())) throw ApiException.invalid("工作紀錄欄位不允許。");
            Object raw = input.get("text");
            String value = raw == null ? "" : raw.toString().trim();
            if (value.isEmpty() || value.length() > 4000) throw ApiException.invalid("工作紀錄須為 1 至 4,000 字元。");
            String source = input.getOrDefault("source", "TEXT").toString();
            if (!Set.of("TEXT", "VOICE").contains(source)) throw ApiException.invalid("工作紀錄來源格式不正確。");
            payload.put("text", value);
            payload.put("source", source);
            return payload;
        }

        if (!Set.of("diagnosisMessageId", "itemIndex", "result", "note").containsAll(input.keySet())) {
            throw ApiException.invalid("排查結果欄位不允許。");
        }
        UUID messageId;
        try { messageId = UUID.fromString(String.valueOf(input.get("diagnosisMessageId"))); }
        catch (Exception exception) { throw ApiException.invalid("diagnosisMessageId 必須是有效的診斷訊息 UUID。"); }
        Object indexValue = input.get("itemIndex");
        if (!(indexValue instanceof Number number) || number.intValue() < 0 || number.doubleValue() != number.intValue()) {
            throw ApiException.invalid("itemIndex 必須是非負整數。");
        }
        String result = input.get("result") == null ? "" : input.get("result").toString();
        if (!Set.of("NORMAL", "ABNORMAL", "SKIPPED").contains(result)) throw ApiException.invalid("排查結果格式不正確。");
        List<Map<String, Object>> messages = jdbcTemplate.query("""
                SELECT m.structured_result::text AS structured_result
                  FROM chat_messages m JOIN chat_sessions s ON s.id=m.session_id
                 WHERE m.id=? AND s.incident_id=? AND m.role='ASSISTANT'
                """, (rs, row) -> readMap(rs.getString("structured_result")), messageId, incidentId);
        if (messages.isEmpty()) throw ApiException.invalid("診斷訊息與目前維修事件不符。");
        Object causes = messages.getFirst().get("possibleCauses");
        if (!(causes instanceof List<?> list) || number.intValue() >= list.size()) {
            throw ApiException.invalid("排查項目不屬於此診斷結果。");
        }
        payload.put("diagnosisMessageId", messageId.toString());
        payload.put("itemIndex", number.intValue());
        payload.put("result", result);
        Object selected = list.get(number.intValue());
        if (selected instanceof Map<?, ?> item) {
            Object check = item.get("check") == null ? item.get("cause") : item.get("check");
            payload.put("text", "檢查項目：" + String.valueOf(check) + "；結果：" +
                    Map.of("NORMAL", "正常", "ABNORMAL", "異常", "SKIPPED", "未檢查").get(result));
        }
        Object noteValue = input.get("note");
        if (noteValue != null) {
            String note = noteValue.toString().trim();
            if (note.length() > 1000) throw ApiException.invalid("排查補充不可超過 1,000 字元。");
            if (!note.isEmpty()) payload.put("note", note);
        }
        return payload;
    }

    private void ensureIncidentExists(UUID id) {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_incidents WHERE id=?", Integer.class, id);
        if (count == null || count == 0) throw ApiException.notFound("找不到指定維修事件。");
    }

    private RowMapper<ApiDtos.MaintenanceActivityResponse> activityMapper() {
        return (rs, row) -> new ApiDtos.MaintenanceActivityResponse(rs.getObject("id", UUID.class), rs.getString("kind"),
                rs.getString("actor"), rs.getTimestamp("occurred_at").toInstant(), readMap(rs.getString("payload")));
    }

    private ApiDtos.MaintenanceActivityResponse activity(UUID id) {
        List<ApiDtos.MaintenanceActivityResponse> rows = jdbcTemplate.query("""
                SELECT a.id,a.kind,COALESCE(u.username,a.actor_username_snapshot,'已刪除帳號') AS actor,a.occurred_at,a.payload
                  FROM maintenance_activity a LEFT JOIN app_users u ON u.id=a.actor_user_id WHERE a.id=?
                """, activityMapper(), id);
        if (rows.isEmpty()) throw ApiException.notFound("找不到維修工作紀錄。");
        return rows.getFirst();
    }

    private ApiDtos.MaintenanceActivityResponse activityByClientId(UUID incidentId, UUID clientEventId) {
        List<ApiDtos.MaintenanceActivityResponse> rows = jdbcTemplate.query("""
                SELECT a.id,a.kind,COALESCE(u.username,a.actor_username_snapshot,'已刪除帳號') AS actor,a.occurred_at,a.payload
                  FROM maintenance_activity a LEFT JOIN app_users u ON u.id=a.actor_user_id
                 WHERE a.incident_id=? AND a.client_event_id=?
                """, activityMapper(), incidentId, clientEventId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private void insertStateActivity(UUID incidentId, UUID actor, String from, String to, Instant at) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", from);
        payload.put("to", to);
        jdbcTemplate.update("""
                INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,occurred_at,payload)
                VALUES (?,?,?,'STATE_CHANGE',?,?::jsonb)
                """, UUID.randomUUID(), incidentId, actor, Timestamp.from(at), json(payload));
    }
    private String json(Object value) { try { return objectMapper.writeValueAsString(value); } catch (Exception exception) { throw new IllegalStateException("無法序列化維修資料。", exception); } }
    private Timestamp timestamp(Instant value) { return value == null ? null : Timestamp.from(value); }
    private Instant instant(java.sql.ResultSet rs, String name) throws java.sql.SQLException { Timestamp value = rs.getTimestamp(name); return value == null ? null : value.toInstant(); }
    private String nullableCause(String status,String value) { return "CONFIRMED".equals(status) ? value : null; }
    private String actionTaken(String stored) {
        int marker = stored == null ? -1 : stored.lastIndexOf("\n\n備註：");
        return marker < 0 ? stored : stored.substring(0, marker);
    }
    private String notes(String stored) {
        int marker = stored == null ? -1 : stored.lastIndexOf("\n\n備註：");
        return marker < 0 ? null : stored.substring(marker + "\n\n備註：".length());
    }
    private boolean nonBlank(String text) { return text != null && !text.isBlank(); }
    private boolean hasRole(Authentication authentication, String role) { return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch(value -> value.equals("ROLE_" + role)); }
    private void validatePage(int page, int size) { if (page < 0 || size < 1 || size > 100) throw ApiException.invalid("分頁參數超出允許範圍。"); }
    private Object[] append(Object[] items, Object... tail) { Object[] combined = java.util.Arrays.copyOf(items, items.length + tail.length); System.arraycopy(tail,0,combined,items.length,tail.length); return combined; }
    private <T> ApiDtos.PageResponse<T> page(List<T> items,int page,int size,long total) { return new ApiDtos.PageResponse<>(items,page,size,total,total==0?0:(int)Math.ceil((double)total/size)); }

    public record IncidentCreate(String equipmentCode,List<String> alarmOccurrenceIds,UUID assignedUserId) { }
    public record IncidentPatch(Integer version,String status,String causeStatus,String confirmedCause,List<String> alarmOccurrenceIds,UUID assignedUserId) { }
    public record RecordCreate(String equipmentCode,UUID incidentId,List<String> alarmOccurrenceIds,String causeStatus,
                               String confirmedCause,String actionTaken,String result,Instant startedAt,Instant finishedAt,
                               Integer downtimeMinutes,String notes,FeedbackInput feedback) { }
    public record FeedbackInput(Boolean helpful,String comment) { }
    public record FeedbackCreate(UUID messageId,UUID recordId,UUID incidentId,Boolean helpful,String comment) { }
    public record ActivityCreate(UUID clientEventId,String kind,Map<String,Object> payload) { }
    public record ActivitySave(ApiDtos.MaintenanceActivityResponse activity,boolean created) { }
    private record IncidentCurrent(UUID equipmentId,String equipmentCode,String status,String causeStatus,String confirmedCause,UUID assignedUserId,int version) { }
    private record IncidentCause(String status,String causeStatus,String confirmedCause) { }
    private record DraftCurrent(int version,String state,Instant expiresAt,String payload,String origin) { }
    private record WorkspaceIncident(String status,String equipmentCode,String causeStatus,String confirmedCause) { }
    private record DraftPrepareResult(String token,boolean expired) { }
    private record DraftFull(UUID id,UUID userId,int version,String state,Instant expiresAt,String payload,
                             String confirmationHash,UUID recordId) { }
}
