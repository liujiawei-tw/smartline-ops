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
            "confirmedCause", "actionTaken", "result", "startedAt", "finishedAt", "downtimeMinutes", "notes", "feedback", "sourceActivityIds");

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
                 WHERE d.user_id=? AND (
                       (d.state='PENDING' AND (d.expires_at>now() OR d.record_id IS NOT NULL) AND
                         ((s.incident_id IS NOT NULL AND d.incident_id=s.incident_id AND d.is_current)
                          OR (s.incident_id IS NULL AND d.incident_id IS NULL AND d.session_id=?)))
                       OR (d.state='CONFIRMED' AND d.record_id IS NOT NULL AND d.session_id=?
                           AND (s.incident_id IS NULL OR d.incident_id=s.incident_id)))
                 ORDER BY CASE WHEN d.state='PENDING' THEN 0 ELSE 1 END,d.updated_at DESC,d.id
                 LIMIT 1
                """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, sessionId, owner, sessionId, sessionId);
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
        if ("RESOLVED".equals(target) || "CLOSED".equals(target)) {
            throw ApiException.conflict("事件完成需先儲存正式維修成果；結案需通過最新設備交付確認。");
        }
        return transactionTemplate.execute(tx -> {
            jdbcTemplate.queryForObject("SELECT version FROM maintenance_incidents WHERE id=? FOR UPDATE", Integer.class, id);
            ApiDtos.IncidentResponse current = incident(id);
            if (current.status().equals(target)) return current;
            List<String> order = List.of("OPEN", "DIAGNOSING", "IN_REPAIR", "RESOLVED", "CLOSED");
            if ("CLOSED".equals(current.status())) throw ApiException.conflict("已結案事件不可修改，復發請建立新報修單。");
            if ("RESOLVED".equals(current.status()) && "IN_REPAIR".equals(target)) throw ApiException.conflict("請使用「繼續維修」明確開始新一輪處理。");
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

    public ApiDtos.PageResponse<ApiDtos.IncidentSummaryResponse> searchIncidents(int page, int size, String equipmentCode,
            String statusGroup, String query) {
        return searchIncidents(page, size, equipmentCode, statusGroup, query, null);
    }

    public ApiDtos.PageResponse<ApiDtos.IncidentSummaryResponse> searchIncidents(int page, int size, String equipmentCode,
            String statusGroup, String query, UUID mineActorId) {
        validatePage(page, size);
        if (statusGroup == null) statusGroup = "ALL";
        if (!Set.of("ALL", "ACTIVE", "PENDING_CLOSE", "CLOSED").contains(statusGroup)) throw ApiException.invalid("statusGroup 格式不正確。");
        if (query != null && query.length() > 120) throw ApiException.invalid("搜尋文字不可超過 120 個字元。");
        String normalized = query == null || query.isBlank() ? null : query.trim().toLowerCase();
        String where = " WHERE (?::varchar IS NULL OR e.code=?)"
                + " AND (?='ALL' OR (?='ACTIVE' AND i.status IN ('OPEN','DIAGNOSING','IN_REPAIR'))"
                + " OR (?='PENDING_CLOSE' AND i.status='RESOLVED') OR (?='CLOSED' AND i.status='CLOSED'))"
                + " AND (?::uuid IS NULL OR EXISTS (SELECT 1 FROM maintenance_activity mine WHERE mine.incident_id=i.id"
                + " AND mine.actor_user_id=? AND mine.kind='REPORT_REQUESTED'))"
                + " AND (?::varchar IS NULL OR strpos(lower(i.incident_no),?)>0 OR strpos(lower(e.code),?)>0"
                + " OR strpos(lower(e.name),?)>0 OR strpos(lower(COALESCE(i.confirmed_cause,'')),?)>0"
                + " OR EXISTS (SELECT 1 FROM maintenance_records r WHERE r.incident_id=i.id AND"
                + " (strpos(lower(r.record_no),?)>0 OR strpos(lower(r.action_taken),?)>0 OR strpos(lower(COALESCE(r.confirmed_cause,'')),?)>0)))";
        Object[] filter = {equipmentCode, equipmentCode, statusGroup, statusGroup, statusGroup, statusGroup,
                mineActorId, mineActorId, normalized, normalized, normalized, normalized, normalized, normalized, normalized, normalized};
        Long total = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id" + where,
                Long.class, filter);
        String summarySql = """
                SELECT i.id,i.incident_no,e.code AS equipment_code,e.name AS equipment_name,em.code AS model_code,
                       i.status,i.opened_at,i.started_at,i.closed_at,i.version,
                       COALESCE((SELECT u.username FROM app_users u WHERE u.id=i.assigned_user_id),
                         (SELECT d.username FROM deleted_user_references ref JOIN deleted_user_accounts d ON d.id=ref.deleted_user_id
                           WHERE ref.table_name='maintenance_incidents' AND ref.column_name='assigned_user_id' AND ref.row_id=i.id LIMIT 1)) AS assigned_user_name,
                       GREATEST(i.opened_at,COALESCE(i.started_at,i.opened_at),
                         COALESCE((SELECT max(a.occurred_at) FROM maintenance_activity a WHERE a.incident_id=i.id),i.opened_at),
                         COALESCE((SELECT max(r.confirmed_at) FROM maintenance_records r WHERE r.incident_id=i.id),i.opened_at)) AS updated_at,
                       (SELECT count(*) FROM incident_fault_events x WHERE x.incident_id=i.id) AS alarm_count,
                       COALESCE((SELECT jsonb_agg(jsonb_build_object('code',p.code,'title',p.title,'severity',p.severity))
                           FROM (SELECT fc.code,fc.title,fc.severity FROM incident_fault_events x
                                   JOIN fault_events fe ON fe.id=x.fault_event_id JOIN fault_codes fc ON fc.id=fe.fault_code_id
                                  WHERE x.incident_id=i.id ORDER BY fc.code LIMIT 2) p),'[]'::jsonb)::text AS alarm_preview,
                       (SELECT count(*) FROM maintenance_activity a WHERE a.incident_id=i.id) AS activity_count,
                       (SELECT count(*) FROM maintenance_records r WHERE r.incident_id=i.id) AS record_count,
                       (SELECT jsonb_build_object('id',a.id,'kind',a.kind,'summary',COALESCE(a.payload->>'text',a.payload->>'actionTaken',a.payload->>'toStatus',a.kind),
                                  'occurredAt',a.occurred_at,'actor',COALESCE(u.username,a.actor_username_snapshot,'已刪除帳號'))
                          FROM maintenance_activity a LEFT JOIN app_users u ON u.id=a.actor_user_id
                         WHERE a.incident_id=i.id ORDER BY a.occurred_at DESC,a.id DESC LIMIT 1)::text AS latest_activity
                  FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id
                  JOIN equipment_models em ON em.id=e.model_id
                """;
        List<ApiDtos.IncidentSummaryResponse> items = jdbcTemplate.query(summarySql + where
                        + " ORDER BY updated_at DESC,i.id DESC LIMIT ? OFFSET ?",
                (rs, row) -> new ApiDtos.IncidentSummaryResponse(rs.getObject("id", UUID.class), rs.getString("incident_no"),
                        rs.getString("equipment_code"), rs.getString("equipment_name"), rs.getString("model_code"), rs.getString("status"),
                        instant(rs, "opened_at"), instant(rs, "started_at"), instant(rs, "closed_at"), instant(rs, "updated_at"),
                        rs.getInt("version"), rs.getInt("alarm_count"), readListOfMaps(rs.getString("alarm_preview")),
                        rs.getInt("activity_count"), rs.getInt("record_count"), readOptionalMap(rs.getString("latest_activity")), rs.getString("assigned_user_name")),
                append(filter, size, page * size));
        return page(items, page, size, total == null ? 0 : total);
    }

    public ApiDtos.IncidentSummaryCounts incidentSummaryCounts() {
        return incidentSummaryCounts(null);
    }

    public ApiDtos.IncidentSummaryCounts incidentSummaryCounts(UUID mineActorId) {
        return jdbcTemplate.queryForObject("""
                SELECT count(*) FILTER (WHERE i.status IN ('OPEN','DIAGNOSING','IN_REPAIR')) AS active,
                       count(*) FILTER (WHERE i.status='RESOLVED') AS pending_close,
                       count(*) FILTER (WHERE i.status='CLOSED') AS closed
                  FROM maintenance_incidents i
                 WHERE (?::uuid IS NULL OR EXISTS (SELECT 1 FROM maintenance_activity mine WHERE mine.incident_id=i.id
                       AND mine.actor_user_id=? AND mine.kind='REPORT_REQUESTED'))
                """, (rs, row) -> new ApiDtos.IncidentSummaryCounts(rs.getLong("active"), rs.getLong("pending_close"), rs.getLong("closed")),
                mineActorId, mineActorId);
    }

    public UUID authenticatedUserId(Authentication authentication) { return userId(authentication.getName()); }

    public ApiDtos.MaintenanceResolveResponse resolveMaintenance(String incident, String record) {
        if ((incident == null) == (record == null)) throw ApiException.invalid("incident 與 record 必須且只能提供一個。");
        if (incident != null) {
            UUID id = findIncidentReference(incident);
            return new ApiDtos.MaintenanceResolveResponse(id, null);
        }
        UUID recordId = findRecordReference(record);
        UUID incidentId = jdbcTemplate.query("SELECT incident_id FROM maintenance_records WHERE id=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, recordId);
        if (incidentId == null) throw ApiException.notFound("找不到指定正式維修紀錄。");
        return new ApiDtos.MaintenanceResolveResponse(incidentId, recordId);
    }

    public List<ApiDtos.AlarmResponse> incidentAlarms(UUID incidentId) {
        ensureIncidentExists(incidentId);
        return jdbcTemplate.query("""
                SELECT fe.id,fe.occurrence_id,e.code AS equipment_code,em.code AS model_code,fc.code,fc.title,fc.severity,
                       fe.status,fe.raised_at,fe.cleared_at,fe.acknowledged_at,fe.incident_id,fe.evidence
                  FROM incident_fault_events x JOIN fault_events fe ON fe.id=x.fault_event_id
                  JOIN equipment e ON e.id=fe.equipment_id JOIN equipment_models em ON em.id=e.model_id
                  JOIN fault_codes fc ON fc.id=fe.fault_code_id
                 WHERE x.incident_id=? ORDER BY fe.raised_at,fe.occurrence_id
                """, (rs, row) -> new ApiDtos.AlarmResponse(rs.getObject("id", UUID.class), rs.getObject("occurrence_id", UUID.class),
                rs.getString("equipment_code"), rs.getString("model_code"), rs.getString("code"), rs.getString("title"),
                rs.getString("severity"), rs.getString("status"), instant(rs, "raised_at"), instant(rs, "cleared_at"),
                instant(rs, "acknowledged_at"), rs.getObject("incident_id", UUID.class), readMap(rs.getString("evidence"))), incidentId);
    }

    public ApiDtos.IncidentResponse getIncident(UUID id) { return incident(id); }

    public ApiDtos.MaintenanceRecordResponse getRecord(UUID id) { return record(id); }

    public ApiDtos.PageResponse<ApiDtos.MaintenanceRecordResponse> recordsByIncident(UUID incidentId, int page, int size) {
        return listRecords(page, size, null, incidentId, null, null);
    }

    public Instant latestRecordConfirmation(UUID incidentId) {
        return jdbcTemplate.query("SELECT max(confirmed_at) FROM maintenance_records WHERE incident_id=?",
                rs -> rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).toInstant() : null, incidentId);
    }

    public UUID latestRecordId(UUID incidentId) {
        return jdbcTemplate.query("SELECT id FROM maintenance_records WHERE incident_id=? ORDER BY confirmed_at DESC,id DESC LIMIT 1",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, incidentId);
    }

    public ApiDtos.PageResponse<ApiDtos.MaintenanceActivityResponse> listActivities(UUID incidentId, int page, int size, String order) {
        validatePage(page, size);
        if (!Set.of("asc", "desc").contains(order)) throw ApiException.invalid("活動排序參數不正確。");
        ensureIncidentExists(incidentId);
        Long total = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_activity WHERE incident_id=?", Long.class, incidentId);
        List<ApiDtos.MaintenanceActivityResponse> items = jdbcTemplate.query("""
                SELECT a.id,a.kind,COALESCE(u.username,a.actor_username_snapshot,'已刪除帳號') AS actor,a.occurred_at,a.payload,a.client_event_id
                  FROM maintenance_activity a LEFT JOIN app_users u ON u.id=a.actor_user_id
                 WHERE a.incident_id=? ORDER BY a.occurred_at %s,a.id %s LIMIT ? OFFSET ?
                """.formatted(order, order), activityMapper(), incidentId, size, page * size);
        return page(items, page, size, total == null ? 0 : total);
    }

    public ApiDtos.PageResponse<ApiDtos.MaintenanceActivityResponse> listActivities(UUID incidentId, int page, int size) {
        return listActivities(incidentId, page, size, "asc");
    }

    /** Only actual, same-incident work and user observations after the latest formal-record cursor. */
    public ApiDtos.MaintenanceActivityResponse reportOrigin(UUID incidentId) {
        ensureIncidentExists(incidentId);
        return jdbcTemplate.query("""
                SELECT a.id,a.kind,COALESCE(u.username,a.actor_username_snapshot,'已刪除帳號') AS actor,
                       a.occurred_at,a.payload,a.client_event_id
                  FROM maintenance_activity a LEFT JOIN app_users u ON u.id=a.actor_user_id
                 WHERE a.incident_id=? AND a.kind='REPORT_REQUESTED'
                 ORDER BY a.occurred_at,a.id LIMIT 1
                """, activityMapper(), incidentId).stream().findFirst().orElse(null);
    }

    public List<ApiDtos.MaintenanceActivityResponse> reportSourceActivities(UUID incidentId) {
        ensureIncidentExists(incidentId);
        return jdbcTemplate.query("""
                SELECT a.id,a.kind,COALESCE(u.username,a.actor_username_snapshot,'已刪除帳號') AS actor,
                       a.occurred_at,a.payload,a.client_event_id
                  FROM maintenance_activity a LEFT JOIN app_users u ON u.id=a.actor_user_id
                 WHERE a.incident_id=? AND a.kind IN ('NOTE','CHECK_RESULT','REPORT_REQUESTED')
                   AND NOT EXISTS (SELECT 1 FROM maintenance_activity c
                         WHERE c.incident_id=a.incident_id AND c.kind='RECORD_CONFIRMED'
                           AND jsonb_exists(c.payload->'sourceActivityIds', a.id::text))
                   AND (NOT EXISTS (SELECT 1 FROM maintenance_activity c WHERE c.incident_id=a.incident_id
                                    AND c.kind='RECORD_CONFIRMED' AND NOT jsonb_exists(c.payload,'sourceActivityIds'))
                        OR (a.occurred_at,a.id) > (SELECT c.occurred_at,c.id FROM maintenance_activity c
                              WHERE c.incident_id=a.incident_id AND c.kind='RECORD_CONFIRMED'
                                AND NOT jsonb_exists(c.payload,'sourceActivityIds')
                              ORDER BY c.occurred_at DESC,c.id DESC LIMIT 1))
                 ORDER BY a.occurred_at,a.id
                """, activityMapper(), incidentId);
    }

    /** 預填、核對 API 與正式提交使用完全相同的非空來源集合。 */
    public List<ApiDtos.MaintenanceActivityResponse> reviewableReportSources(UUID incidentId) {
        return reportSourceActivities(incidentId).stream()
                .filter(value -> !reportSourceContent(value).isBlank()).toList();
    }

    private String reportSourceContent(ApiDtos.MaintenanceActivityResponse activity) {
        Map<String, Object> payload = activity.payload();
        String main = payload.get("text") instanceof String value ? value.trim()
                : payload.get("description") instanceof String value ? value.trim() : "";
        String note = "CHECK_RESULT".equals(activity.kind()) && payload.get("note") instanceof String value ? value.trim() : "";
        return main.isEmpty() ? note : note.isEmpty() ? main : main + "；" + note;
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
                 WHERE user_id=? AND incident_id=? AND state='PENDING' AND is_current
                 ORDER BY updated_at DESC,id LIMIT 1
                """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, owner, incidentId);
        if (id == null) {
            UUID latest = latestRecordId(incidentId);
            if (latest != null) {
                ApiDtos.MaintenanceRecordResponse record = record(latest);
                if ("RESOLVED".equals(record.result()) && !hasCompletedRecordDisposition(record)) {
                    id = jdbcTemplate.query("""
                            SELECT id FROM maintenance_drafts WHERE user_id=? AND incident_id=? AND record_id=?
                             AND state='CONFIRMED' ORDER BY updated_at DESC,id LIMIT 1
                            """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, owner, incidentId, latest);
                }
            }
        }
        if (id == null) return null;
        return draft(id, owner);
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
            if ("RESOLVED".equals(incident.status())) {
                UUID latestRecord = latestRecordId(incidentId);
                if (latestRecord != null && "RESOLVED".equals(record(latestRecord).result())) return null;
            }
            UUID existing = jdbcTemplate.query("""
                    SELECT id FROM maintenance_drafts
                     WHERE user_id=? AND incident_id=? AND state='PENDING' AND is_current
                     ORDER BY updated_at DESC,id LIMIT 1
                    """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, owner, incidentId);
            if (existing != null) {
                // 重開工作台時恢復過期的案件草稿，保留內容和原始來源。
                jdbcTemplate.update("""
                        UPDATE maintenance_drafts SET expires_at='9999-12-31T00:00:00Z',
                               version=version+1,confirmation_hash=NULL,updated_at=now()
                         WHERE id=? AND state='PENDING' AND record_id IS NULL AND expires_at<=now()
                        """, existing);
                return draft(existing);
            }
            ApiDtos.MaintenanceDraftResponse recoverable = workspaceDraft(incidentId, authentication);
            if (recoverable != null) return recoverable;
            UUID id = UUID.randomUUID();
            Instant now = Instant.now();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("equipmentCode", incident.equipmentCode());
            payload.put("incidentId", incidentId.toString());
            payload.put("alarmOccurrenceIds", incidentAlarmIds(incidentId).stream().map(UUID::toString).toList());
            payload.put("causeStatus", incident.causeStatus());
            if (incident.confirmedCause() != null) payload.put("confirmedCause", incident.confirmedCause());
            // 草稿預填與最終確認共用同一個未核對來源集合。
            List<WorkspacePrefillActivity> activities = reviewableReportSources(incidentId).stream()
                    .map(value -> new WorkspacePrefillActivity(value.id(), value.kind(), reportSourceContent(value)))
                    .filter(value -> !value.content().isBlank()).toList();
            List<String> actualWork = activities.stream().filter(value -> Set.of("NOTE", "CHECK_RESULT").contains(value.kind()))
                    .map(WorkspacePrefillActivity::content).filter(value -> value != null && !value.isBlank()).toList();
            List<String> observations = activities.stream().filter(value -> "REPORT_REQUESTED".equals(value.kind()))
                    .map(WorkspacePrefillActivity::content).filter(value -> value != null && !value.isBlank())
                    .map(value -> "現場觀察：" + value).toList();
            if (!actualWork.isEmpty()) payload.put("actionTaken", String.join("\n", actualWork));
            if (!observations.isEmpty()) payload.put("notes", String.join("\n", observations));
            payload.put("sourceActivityIds", activities.stream().filter(value -> value.content() != null && !value.content().isBlank()).map(value -> value.id().toString()).toList());
            payload.put("result", "UNKNOWN");
            jdbcTemplate.update("""
                    INSERT INTO maintenance_drafts(id,user_id,incident_id,payload,version,state,expires_at,created_at,updated_at,origin,is_current)
                    VALUES (?,?,?,?::jsonb,0,'PENDING','9999-12-31T00:00:00Z',?,?, 'WORKSPACE',true)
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
            if ("CLOSED".equals(current.status())) throw ApiException.conflict("已結案事件為唯讀；設備再次異常時請建立新報修。");
            if (patch.version() == null || patch.version() != current.version()) throw ApiException.conflict("事件版本已更新，請重新載入。");
            String nextStatus = patch.status() == null ? current.status() : patch.status();
            if (!current.status().equals(nextStatus) && Set.of("RESOLVED", "CLOSED").contains(nextStatus)) {
                throw ApiException.conflict("事件完成需先儲存正式維修成果；結案需通過最新設備交付確認。");
            }
            if ("RESOLVED".equals(current.status()) && "IN_REPAIR".equals(nextStatus)) {
                throw ApiException.conflict("請使用「繼續維修」明確開始新一輪處理。");
            }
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

    /** 只有最新已確認且結果為 RESOLVED 的正式紀錄可將處理中事件移入待交付。 */
    public ApiDtos.IncidentResponse resolveAfterConfirmedRecord(UUID incidentId, UUID recordId, Authentication authentication) {
        return resolveAfterConfirmedRecord(incidentId, recordId, null, authentication);
    }

    public ApiDtos.IncidentResponse resolveAfterConfirmedRecord(UUID incidentId, UUID recordId, Integer expectedVersion, Authentication authentication) {
        if (!hasRole(authentication, "ENGINEER") && !hasRole(authentication, "ADMIN")) throw ApiException.forbidden("需要工程師權限。");
        return transactionTemplate.execute(status -> {
            IncidentCurrent current = jdbcTemplate.query("""
                    SELECT i.equipment_id,e.code AS equipment_code,i.status,i.cause_status,i.confirmed_cause,i.assigned_user_id,i.version
                      FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id
                     WHERE i.id=? FOR UPDATE OF i
                    """, rs -> rs.next() ? new IncidentCurrent(rs.getObject("equipment_id", UUID.class), rs.getString("equipment_code"),
                    rs.getString("status"), rs.getString("cause_status"), rs.getString("confirmed_cause"),
                    rs.getObject("assigned_user_id", UUID.class), rs.getInt("version")) : null, incidentId);
            if (current == null) throw ApiException.notFound("找不到指定維修事件。");
            UUID latest = latestRecordId(incidentId);
            if (!recordId.equals(latest)) throw ApiException.conflict("此紀錄已不是最新維修成果，請重新載入事件。");
            ApiDtos.MaintenanceRecordResponse record = record(recordId);
            if (!incidentId.equals(record.incidentId()) || !"RESOLVED".equals(record.result()))
                throw ApiException.conflict("只有本事件最新且已排除的正式維修成果可進入待交付。");
            if (hasCompletedRecordDisposition(record) || "RESOLVED".equals(current.status())) return incident(incidentId);
            if (!"IN_REPAIR".equals(current.status())) throw ApiException.conflict("請先由工程師接手此事件，再確認維修成果。");
            if (Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM maintenance_drafts WHERE record_id=? AND state<>'CONFIRMED')
                    """, Boolean.class, recordId)))
                throw ApiException.conflict("正式紀錄仍有確認步驟待完成。");
            Integer savedVersion = incidentVersionAfterRecord(incidentId, recordId);
            boolean sourceChanged = hasUnreviewedReportSources(incidentId);
            // 不因續作而沿用更新後的案件版本。保留正式成果，將本次處置明確收束為需新一輪維修。
            if (savedVersion == null || savedVersion != current.version()
                    || (expectedVersion != null && !expectedVersion.equals(savedVersion)) || sourceChanged) {
                jdbcTemplate.update("""
                        INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,occurred_at,payload)
                        VALUES (?,?,?,'SUBMISSION_RECOVERED',?,?::jsonb)
                        """, UUID.randomUUID(), incidentId, userId(authentication.getName()), Timestamp.from(Instant.now()),
                        json(Map.of("recordId",recordId.toString(),"statusOutcome","REVIEW_REQUIRED",
                                "summary","正式紀錄已保留，但案件或工作來源已變更；維持維修中，請核對最新工作並建立新一輪成果。")));
                return incident(incidentId);
            }
            Instant now = Instant.now();
            jdbcTemplate.update("UPDATE maintenance_incidents SET status='RESOLVED',resolved_at=?,version=version+1 WHERE id=? AND version=?",
                    Timestamp.from(now), incidentId, current.version());
            jdbcTemplate.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,occurred_at,payload)
                    VALUES (?,?,?,'STATE_CHANGE',?,?::jsonb)
                    """, UUID.randomUUID(), incidentId, userId(authentication.getName()), Timestamp.from(now),
                    json(Map.of("from","IN_REPAIR","to","RESOLVED","recordId",recordId.toString())));
            return incident(incidentId);
        });
    }

    /** Three-role event timeline; control previews/grants never leave the server for OPERATOR. */
    public ApiDtos.PageResponse<ApiDtos.MaintenanceActivityResponse> listActivities(UUID incidentId, int page, int size,
            String order, Authentication authentication) {
        ApiDtos.PageResponse<ApiDtos.MaintenanceActivityResponse> result = listActivities(incidentId, page, size, order);
        if (!hasRole(authentication, "OPERATOR")) return result;
        List<ApiDtos.MaintenanceActivityResponse> redacted = result.items().stream().map(activity -> {
            if (!"CONTROL_ACTION".equals(activity.kind())) return activity;
            return new ApiDtos.MaintenanceActivityResponse(activity.id(), activity.kind(), activity.actor(), activity.occurredAt(),
                    Map.of("summary", "模擬設備控制狀態有更新。"), null);
        }).toList();
        return new ApiDtos.PageResponse<>(redacted, result.page(), result.size(), result.totalElements(), result.totalPages());
    }

    public ApiDtos.PageResponse<ApiDtos.MaintenanceRecordResponse> listRecords(int page, int size, String equipmentCode,
                                                                                UUID incidentId, String result, String causeStatus) {
        return listRecords(page, size, equipmentCode, incidentId, result, causeStatus, null);
    }

    public ApiDtos.PageResponse<ApiDtos.MaintenanceRecordResponse> listRecords(int page, int size, String equipmentCode,
                                                                                UUID incidentId, String result, String causeStatus, String query) {
        validatePage(page, size);
        if (result != null && !RECORD_RESULTS.contains(result)) throw ApiException.invalid("result 格式不正確。");
        if (causeStatus != null && !CAUSE_STATES.contains(causeStatus)) throw ApiException.invalid("causeStatus 格式不正確。");
        if (query != null && query.length() > 120) throw ApiException.invalid("搜尋文字不可超過 120 個字元。");
        String normalized = query == null || query.isBlank() ? null : query.trim().toLowerCase();
        String where = " WHERE (?::varchar IS NULL OR e.code=?) AND (?::uuid IS NULL OR r.incident_id=?)"
                + " AND (?::varchar IS NULL OR r.result=?) AND (?::varchar IS NULL OR r.cause_status=?)"
                + " AND (?::varchar IS NULL OR strpos(lower(r.record_no),?)>0 OR strpos(lower(e.code),?)>0"
                + " OR strpos(lower(r.action_taken),?)>0 OR strpos(lower(COALESCE(r.confirmed_cause,'')),?)>0)";
        Object[] params = {equipmentCode, equipmentCode, incidentId, incidentId, result, result, causeStatus, causeStatus,
                normalized, normalized, normalized, normalized, normalized};
        Long total = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_records r JOIN equipment e ON e.id=r.equipment_id" + where,
                Long.class, params);
        List<UUID> ids = jdbcTemplate.query("SELECT r.id FROM maintenance_records r JOIN equipment e ON e.id=r.equipment_id" + where
                        + " ORDER BY r.confirmed_at DESC,r.id LIMIT ? OFFSET ?",
                (rs, row) -> rs.getObject(1, UUID.class), append(params, size, page * size));
        return page(ids.stream().map(this::record).toList(), page, size, total == null ? 0 : total);
    }

    public String prepareDraftConfirmation(UUID id, Integer version, Authentication authentication) {
        return prepareDraftConfirmation(id, version, null, authentication);
    }

    public String prepareDraftConfirmation(UUID id, Integer version, Integer incidentVersion, Authentication authentication) {
        // 只有草稿所屬使用者能在版本、期限與必填欄位通過檢查後取得高熵確認 token；資料庫只保存雜湊。
        UUID user = userId(authentication.getName());
        DraftPrepareResult prepared = transactionTemplate.execute(status -> {
            DraftFull draft = draftFull(id, user, true);
            if ("CONFIRMED".equals(draft.state())) return new DraftPrepareResult(null, false);
            if (!"PENDING".equals(draft.state())) throw ApiException.conflict("草稿已失效或已取消。");
            if (draft.recordId() == null && draft.expiresAt().isBefore(Instant.now())) {
                jdbcTemplate.update("UPDATE maintenance_drafts SET state='EXPIRED',confirmation_hash=NULL WHERE id=? AND state='PENDING'", id);
                return new DraftPrepareResult(null, true);
            }
            if (version == null || version != draft.version()) throw ApiException.conflict("草稿版本已更新，請重新載入。");
            Map<String, Object> payload = readMap(draft.payload());
            List<String> missing = draft(id, user).missingFields();
            if (draft.recordId() == null && draft(id, user).legacyConflictCount() > 0) throw ApiException.conflict("此事件仍有舊草稿待比較，請先完成草稿 reconciliation。");
            if (draft.recordId() == null && !missing.isEmpty()) throw ApiException.invalid("草稿尚缺少必填欄位：" + String.join("、", missing));
            byte[] tokenBytes = new byte[32];
            secureRandom.nextBytes(tokenBytes);
            Long authVersion = jdbcTemplate.query("SELECT auth_version FROM app_users WHERE id=? AND enabled=true AND role IN ('ENGINEER','ADMIN')",
                    rs -> rs.next() ? rs.getLong(1) : null, user);
            if (authVersion == null) throw ApiException.forbidden("原確認者已無工程操作權限。");
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
                    + "." + (incidentVersion == null ? "-" : incidentVersion.toString())
                    + "." + Instant.now().plusSeconds(300).getEpochSecond() + "." + authVersion;
            jdbcTemplate.update("UPDATE maintenance_drafts SET confirmation_hash=? WHERE id=? AND user_id=? AND version=? AND state='PENDING'",
                    hashToken(token), id, user, version);
            return new DraftPrepareResult(token, false);
        });
        if (prepared.expired()) throw ApiException.conflict("草稿已過期，請重新整理對話。");
        return prepared.token();
    }

    public List<String> assertReportSourcesReviewed(UUID incidentId, Map<String, Object> payload) {
        Set<String> reviewed = payload.get("sourceActivityIds") instanceof List<?> ids
                ? ids.stream().map(String::valueOf).collect(java.util.stream.Collectors.toSet()) : Set.of();
        List<String> required = reviewableReportSources(incidentId).stream()
                .map(value -> value.id().toString()).toList();
        if (!reviewed.containsAll(required))
            throw ApiException.conflict("本次工作有尚未核對的來源，請回維修成果核對後再確認。");
        if (!new HashSet<>(required).containsAll(reviewed))
            throw ApiException.conflict("部分工作來源已由其他維修成果使用或不屬於本輪；請重新核對本輪來源。");
        return required;
    }

    public ApiDtos.MaintenanceRecordResponse createDraftRecordFromMcp(UUID draftId, int version, String confirmationToken) {
        // MCP 寫入必須先由使用者取得一次性確認 token；交易內再次檢查版本、期限與草稿所屬使用者。
        UUID recordId = transactionTemplate.execute(status -> {
            // 與工作來源及聊天草稿寫入使用一致的案件→草稿鎖定順序。
            DraftFull initial = draftFull(draftId, null, false);
            UUID incidentId = parseUuid(readMap(initial.payload()).get("incidentId"));
            if (incidentId == null) throw ApiException.invalid("請先關聯維修事件。");
            Integer lockedVersion = jdbcTemplate.queryForObject("SELECT version FROM maintenance_incidents WHERE id=? FOR UPDATE", Integer.class, incidentId);
            DraftFull draft = draftFull(draftId, null, true);
            if ("CONFIRMED".equals(draft.state())) throw ApiException.forbidden("草稿確認 token 已使用。");
            verifyDraftConfirmation(draft, version, confirmationToken);
            if (!incidentId.equals(parseUuid(readMap(draft.payload()).get("incidentId"))))
                throw ApiException.conflict("草稿所屬案件已變更，請重新核對。");
            if (draft.recordId() != null) return draft.recordId();
            String reviewedVersion = confirmationToken.split("\\.", -1)[1];
            if (!"-".equals(reviewedVersion) && !String.valueOf(lockedVersion).equals(reviewedVersion))
                throw ApiException.conflict("案件已更新，請重新核對維修成果。");
            // 所有提交入口均受同一案件鎖保護；前端按鈕停用不是安全邊界。
            UUID controlledEquipment = jdbcTemplate.queryForObject("SELECT equipment_id FROM maintenance_incidents WHERE id=?", UUID.class, incidentId);
            jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", rs -> null, "equipment-control:"+controlledEquipment);
            Boolean controlPending = jdbcTemplate.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM maintenance_activity a
                      JOIN maintenance_incidents i ON i.id=a.incident_id
                      WHERE i.equipment_id=(SELECT equipment_id FROM maintenance_incidents WHERE id=?)
                      AND a.kind='CONTROL_ACTION' AND a.payload->>'status'='PENDING')
                    """, Boolean.class, incidentId);
            boolean chatControlPending = Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM equipment_control_receipts WHERE equipment_id=? AND payload->>'status'='PENDING')
                    """,Boolean.class,controlledEquipment));
            if (Boolean.TRUE.equals(controlPending) || chatControlPending)
                throw ApiException.conflict("設備控制仍待確認，請先回工作台核對設備回覆。");
            Boolean unfinished = jdbcTemplate.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM maintenance_drafts
                    WHERE incident_id=? AND id<>? AND record_id IS NOT NULL AND state='PENDING')
                    """, Boolean.class, incidentId, draftId);
            if (Boolean.TRUE.equals(unfinished))
                throw ApiException.conflict("此案件已有尚未完成提交的正式紀錄，請先續作原紀錄。");
            UUID previousRecordId = latestRecordId(incidentId);
            if (previousRecordId != null) {
                var previousRecord = record(previousRecordId);
                if ("RESOLVED".equals(previousRecord.result()) && !hasCompletedRecordDisposition(previousRecord))
                    throw ApiException.conflict("已有已排除成果尚待完成狀態轉換，請先續作原紀錄。");
            }
            Map<String, Object> payload = readMap(draft.payload());
            List<String> missing = draft(draftId, null).missingFields();
            if (!missing.isEmpty()) throw ApiException.invalid("草稿尚缺少必填欄位。");
            RecordCreate request = recordFromPayload(payload);
            validateRecord(request);
            // 不以提交時間切斷新工作；只消耗使用者確實核對過的來源 ID。
            List<String> required = assertReportSourcesReviewed(incidentId, payload);
            String origin = jdbcTemplate.queryForObject("SELECT origin FROM maintenance_drafts WHERE id=?", String.class, draftId);
            UUID id = saveRecord(request, draft.userId(), "draft:" + draftId,
                    "WORKSPACE".equals(origin) ? "INPUT_FORM" : "CHAT", required);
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
            return finalizePersistedDraftFeedback(draft);
        });
    }

    // 只能完成已持久化 MR 所對應的原始回饋，不能變更正文、根因、來源或原確認者。
    private UUID finalizePersistedDraftFeedback(DraftFull draft) {
        if (draft.recordId() == null) throw ApiException.conflict("維修紀錄尚未建立。");
        ApiDtos.MaintenanceRecordResponse persisted = record(draft.recordId());
        Map<String,Object> payload = readMap(draft.payload());
        if (!persisted.incidentId().equals(parseUuid(payload.get("incidentId"))))
            throw ApiException.conflict("正式紀錄與原確認資料不一致，無法自動續作。");
        Object feedbackValue = payload.get("feedback");
        UUID feedbackId = null;
        if (feedbackValue instanceof Map<?,?> feedback && (feedback.get("helpful") != null || nonBlank(text(feedback.get("comment"))))) {
            feedbackId = feedbackIdForDraft(draft);
            if (feedbackId == null) {
                feedbackId = draftFeedbackId(draft.id());
                jdbcTemplate.update("""
                        INSERT INTO diagnosis_feedback(id,message_id,maintenance_record_id,incident_id,helpful,comment,submitted_by,confirmed_at,synthetic)
                        VALUES (?,NULL,?,?,?,?,?,?,false)
                        """, feedbackId, draft.recordId(), persisted.incidentId(),
                        feedback.get("helpful") instanceof Boolean value ? value : null, text(feedback.get("comment")),
                        draft.userId(), Timestamp.from(Instant.now()));
                // 永久刪除帳號的原確認者身分由既有歷史關聯保留，而不是冒名記為接管者。
                if (draft.userId()==null && feedbackId!=null) jdbcTemplate.update("""
                        INSERT INTO deleted_user_references(deleted_user_id,table_name,column_name,row_id)
                        SELECT deleted_user_id,'diagnosis_feedback','submitted_by',?
                          FROM deleted_user_references WHERE table_name='maintenance_drafts' AND column_name='user_id' AND row_id=?
                        ON CONFLICT DO NOTHING
                        """,feedbackId,draft.id());
            }
        }
        jdbcTemplate.update("UPDATE maintenance_drafts SET state='CONFIRMED',confirmation_hash=NULL WHERE id=? AND record_id=?",
                draft.id(),draft.recordId());
        return feedbackId;
    }

    /** 只提供既有正式 MR 摘要，不讓其他帳號讀取或修改私有草稿。 */
    public ApiDtos.MaintenanceRecordResponse unavailableOwnerSubmission(UUID incidentId, Authentication authentication) {
        if (!hasRole(authentication,"ENGINEER") && !hasRole(authentication,"ADMIN")) throw ApiException.forbidden("需要工程師權限。");
        ensureIncidentExists(incidentId);
        UUID latest = latestRecordId(incidentId);
        List<UUID> ids = jdbcTemplate.query("""
                SELECT d.id FROM maintenance_drafts d LEFT JOIN app_users u ON u.id=d.user_id
                 WHERE d.incident_id=? AND d.record_id IS NOT NULL
                   AND (u.id IS NULL OR NOT u.enabled OR u.role NOT IN ('ENGINEER','ADMIN'))
                   AND (d.state<>'CONFIRMED' OR d.record_id=?)
                 ORDER BY d.updated_at,d.id
                """,(rs,row)->rs.getObject(1,UUID.class),incidentId,latest);
        for(UUID id:ids){
            DraftFull draft=draftFull(id,null,false);
            ApiDtos.MaintenanceRecordResponse saved=record(draft.recordId());
            boolean feedbackRequired=readMap(draft.payload()).get("feedback") instanceof Map<?,?> feedback
                    && (feedback.get("helpful")!=null || nonBlank(text(feedback.get("comment"))));
            if (!"CONFIRMED".equals(draft.state()) || (feedbackRequired && feedbackIdForDraft(draft)==null) ||
                    (saved.id().equals(latest) && "IN_REPAIR".equals(incident(incidentId).status()) && "RESOLVED".equals(saved.result()) && !hasCompletedRecordDisposition(saved)))
                return saved;
        }
        return null;
    }

    /** 明確接管既有 MR 的未完成步驟；不重新確認內容，不發送控制命令，也不自動結案。 */
    public ApiDtos.MaintenanceRecordResponse recoverUnavailableOwnerSubmission(UUID incidentId, UUID recordId, Authentication authentication) {
        if (!hasRole(authentication,"ENGINEER") && !hasRole(authentication,"ADMIN")) throw ApiException.forbidden("需要工程師權限。");
        if (recordId==null) throw ApiException.invalid("請先核對要續作的正式紀錄。");
        UUID actor=userId(authentication.getName());
        return transactionTemplate.execute(tx->{
            jdbcTemplate.queryForObject("SELECT id FROM maintenance_incidents WHERE id=? FOR UPDATE",UUID.class,incidentId);
            ApiDtos.MaintenanceRecordResponse saved=record(recordId);
            if (!incidentId.equals(saved.incidentId())) throw ApiException.invalid("正式紀錄與案件不一致。");
            UUID draftId=jdbcTemplate.query("""
                    SELECT d.id FROM maintenance_drafts d LEFT JOIN app_users u ON u.id=d.user_id
                    WHERE d.incident_id=? AND d.record_id=?
                      AND (u.id IS NULL OR NOT u.enabled OR u.role NOT IN ('ENGINEER','ADMIN'))
                    ORDER BY d.updated_at DESC,d.id LIMIT 1
                    """,rs->rs.next()?rs.getObject(1,UUID.class):null,incidentId,recordId);
            if(draftId==null) throw ApiException.conflict("原確認者仍可操作，請由本人完成原提交。");
            DraftFull draft=draftFull(draftId,null,true);
            boolean feedbackRequired=readMap(draft.payload()).get("feedback") instanceof Map<?,?> feedback
                    && (feedback.get("helpful")!=null || nonBlank(text(feedback.get("comment"))));
            boolean incomplete=!"CONFIRMED".equals(draft.state()) || (feedbackRequired && feedbackIdForDraft(draft)==null);
            boolean resolve=recordId.equals(latestRecordId(incidentId)) && "IN_REPAIR".equals(incident(incidentId).status()) && "RESOLVED".equals(saved.result()) && !hasCompletedRecordDisposition(saved);
            if(!incomplete && !resolve)return saved;
            if(incomplete)finalizePersistedDraftFeedback(draft);
            if(resolve)resolveAfterConfirmedRecord(incidentId,recordId,authentication);
            jdbcTemplate.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,actor_username_snapshot,kind,occurred_at,payload)
                    VALUES (?,?,?,?,'SUBMISSION_RECOVERED',?,?::jsonb)
                    """,UUID.randomUUID(),incidentId,actor,authentication.getName(),Timestamp.from(Instant.now()),
                    json(Map.of("recordId",recordId.toString(),"summary","原確認者不可用，已續作原正式紀錄；未修改原確認內容。")));
            return saved;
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

    private UUID saveRecord(RecordCreate request, UUID actor, String idempotencyKey, String source, List<String> sourceIds) {
        UUID equipment = equipmentId(request.equipmentCode());
        verifyIncidentEquipment(request.incidentId(), equipment);
        String currentStatus = jdbcTemplate.query("SELECT status FROM maintenance_incidents WHERE id=? FOR UPDATE", rs -> rs.next() ? rs.getString(1) : null, request.incidentId());
        if (!"IN_REPAIR".equals(currentStatus)) throw ApiException.conflict("案件已離開維修中狀態，不能再建立此輪正式紀錄。");
        List<UUID> alarmIds = parseAlarmIds(request.alarmOccurrenceIds());
        validateAlarmIds(request.equipmentCode(), alarmIds, true);
        UUID id = UUID.randomUUID();
        String number = "MR-" + Instant.now().toString().replaceAll("[-:T.Z]", "").substring(0, 8)
                + "-" + id.toString().substring(0, 8);
        String action = request.actionTaken().trim();
        String reportNotes = request.notes() == null ? "" : request.notes().trim();
        Instant confirmed = Instant.now();
        jdbcTemplate.update("""
                INSERT INTO maintenance_records(id,record_no,incident_id,equipment_id,cause_status,confirmed_cause,
                    action_taken,result,started_at,finished_at,downtime_minutes,created_by,confirmed_at,source,idempotency_key,synthetic,report_notes)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,false,?)
                """, id, number, request.incidentId(), equipment, request.causeStatus(), nullableCause(request.causeStatus(), request.confirmedCause()),
                action, request.result(), timestamp(request.startedAt()), timestamp(request.finishedAt()), request.downtimeMinutes(),
                actor, Timestamp.from(confirmed), source, idempotencyKey, reportNotes);
        for (UUID alarmId : alarmIds) {
            UUID eventId = faultEventId(alarmId);
            jdbcTemplate.update("INSERT INTO maintenance_record_fault_events(maintenance_record_id,fault_event_id) VALUES (?,?)",
                    id, eventId);
            attachAlarmToIncident(request.incidentId(), alarmId, confirmed);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        // 與正式 MR 同交易保存經人工確認的根因；不再由 AI 草稿提前改寫案件。
        jdbcTemplate.update("""
                UPDATE maintenance_incidents SET cause_status=?,confirmed_cause=?,version=version+1
                 WHERE id=?
                """, request.causeStatus(), nullableCause(request.causeStatus(), request.confirmedCause()), request.incidentId());
        payload.put("recordId", id.toString());
        payload.put("result", request.result());
        payload.put("actionTaken", request.actionTaken().trim());
        payload.put("sourceActivityIds", sourceIds);
        payload.put("incidentVersionAfterRecord", jdbcTemplate.queryForObject("SELECT version FROM maintenance_incidents WHERE id=?", Integer.class, request.incidentId()));
        jdbcTemplate.update("""
                INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,occurred_at,payload)
                VALUES (?,?,?,'RECORD_CONFIRMED',?,?::jsonb)
                """, UUID.randomUUID(), request.incidentId(), actor, Timestamp.from(confirmed), json(payload));
        return id;
    }

    public Integer incidentVersionAfterRecord(UUID incidentId, UUID recordId) {
        return jdbcTemplate.query("""
                SELECT (payload->>\'incidentVersionAfterRecord\')::int FROM maintenance_activity
                WHERE incident_id=? AND kind=\'RECORD_CONFIRMED\' AND payload->>\'recordId\'=?
                ORDER BY occurred_at DESC LIMIT 1
                """, rs -> rs.next() ? rs.getObject(1, Integer.class) : null, incidentId, recordId.toString());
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
        if (draft.recordId() == null && draft.expiresAt().isBefore(Instant.now())) throw ApiException.conflict("草稿已過期。");
        if (token == null || draft.confirmationHash() == null) throw ApiException.forbidden("草稿確認 token 無效或已使用。");
        byte[] expected = draft.confirmationHash().getBytes(StandardCharsets.US_ASCII);
        byte[] provided = hashToken(token).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, provided)) throw ApiException.forbidden("草稿確認 token 無效或已使用。");
        // 草稿可以長期保存，但人工確認授權只保留五分鐘；續作原紀錄時重新簽發。
        String[] parts = token.split("\\.", -1);
        if (parts.length != 4) throw ApiException.forbidden("草稿確認授權已失效，請重新確認。");
        try {
            if (Long.parseLong(parts[2]) <= Instant.now().getEpochSecond())
                throw ApiException.forbidden("草稿確認授權已逾時，請重新確認或續作原紀錄。");
            long authVersion = Long.parseLong(parts[3]);
            if (!Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM app_users WHERE id=? AND enabled=true
                        AND role IN ('ENGINEER','ADMIN') AND auth_version=?)
                    """, Boolean.class, draft.userId(), authVersion)))
                throw ApiException.forbidden("原確認者的登入權限已變更，請重新登入或依正式續作流程處理。");
        } catch (NumberFormatException cause) {
            throw ApiException.forbidden("草稿確認授權格式不正確。");
        }
    }

    private UUID draftFeedbackId(UUID draftId) {
        return UUID.nameUUIDFromBytes(("maintenance-draft-feedback:" + draftId).getBytes(StandardCharsets.UTF_8));
    }

    private UUID feedbackIdForDraft(DraftFull draft) {
        if (draft.recordId() == null || !(readMap(draft.payload()).get("feedback") instanceof Map<?,?> feedback)) return null;
        UUID deterministic = draftFeedbackId(draft.id());
        // 舊紀錄仍相容，但不把別人另外提交的診斷回饋視為本草稿已完成。
        return jdbcTemplate.query("""
                SELECT f.id FROM diagnosis_feedback f JOIN maintenance_records r ON r.id=f.maintenance_record_id
                 WHERE f.maintenance_record_id=? AND f.incident_id=r.incident_id AND f.message_id IS NULL
                   AND f.helpful IS NOT DISTINCT FROM CAST(? AS boolean)
                   AND f.comment IS NOT DISTINCT FROM CAST(? AS text)
                   AND (f.id=? OR (f.submitted_by IS NOT DISTINCT FROM CAST(? AS uuid)
                        AND (f.submitted_by IS NOT NULL OR EXISTS(
                          SELECT 1 FROM deleted_user_references a JOIN deleted_user_references d
                            ON a.deleted_user_id=d.deleted_user_id
                           WHERE a.table_name='diagnosis_feedback' AND a.column_name='submitted_by' AND a.row_id=f.id
                             AND d.table_name='maintenance_drafts' AND d.column_name='user_id' AND d.row_id=?))))
                 ORDER BY (f.id=?) DESC,f.confirmed_at,f.id LIMIT 1
                """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, draft.recordId(),
                feedback.get("helpful") instanceof Boolean value ? value : null, text(feedback.get("comment")),
                deterministic, draft.userId(), draft.id(), deterministic);
    }

    /** 既有正式 MR 已確認但舊版曾錯認回饋完成時，只恢復原始已核對回饋。 */
    public void recoverConfirmedFeedback(UUID id, Authentication authentication) {
        if (!hasRole(authentication,"ENGINEER") && !hasRole(authentication,"ADMIN"))
            throw ApiException.forbidden("需要工程師權限。");
        UUID owner = userId(authentication.getName());
        transactionTemplate.executeWithoutResult(status -> {
            DraftFull draft = draftFull(id, owner, true);
            if (!"CONFIRMED".equals(draft.state()) || draft.recordId()==null)
                throw ApiException.conflict("只能續作已確認的正式紀錄。");
            finalizePersistedDraftFeedback(draft);
        });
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
                parseDowntimeMinutes(payload.get("downtimeMinutes")),
                text(payload.get("notes")), feedback);
    }

    private String hashToken(String token) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException("無法建立草稿確認雜湊。", exception); }
    }

    private Integer parseDowntimeMinutes(Object value) {
        if (value == null) return null;
        if (!(value instanceof Number)) throw ApiException.invalid("停機分鐘數必須是非負整數。");
        try {
            int minutes = new java.math.BigDecimal(value.toString()).intValueExact();
            if (minutes < 0) throw new ArithmeticException();
            return minutes;
        } catch (ArithmeticException | NumberFormatException e) {
            throw ApiException.invalid("停機分鐘數必須是有效的非負整數。");
        }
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
        return saveChatDraft(sessionId, incidentId, changes, null, null, authentication);
    }

    public ApiDtos.MaintenanceDraftResponse saveChatDraft(UUID sessionId, UUID incidentId, Map<String, Object> changes,
            UUID expectedDraftId, Integer expectedVersion, Authentication authentication) {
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
                     WHERE user_id=? AND state='PENDING'
                       AND ((?::uuid IS NOT NULL AND incident_id=? AND is_current)
                            OR (?::uuid IS NULL AND incident_id IS NULL AND session_id=?
                                AND (expires_at>now() OR record_id IS NOT NULL)))
                     ORDER BY updated_at DESC,id LIMIT 1 FOR UPDATE
                    """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null,
                    user, canonicalIncident, canonicalIncident, canonicalIncident, sessionId);
            // AI 回覆期間其他入口可能已改稿；在同一交易內比對模型實際讀取的版本。
            if (expectedVersion != null && (expectedVersion < -1
                    || (expectedVersion == -1 ? existingId != null || expectedDraftId != null
                    : existingId == null || !existingId.equals(expectedDraftId))))
                throw ApiException.conflict("維修草稿已變更，請重新核對後再修改。");
            Instant now = Instant.now();
            Instant expires = now.plus(properties.getMaintenance().getDraftExpiryMinutes(), ChronoUnit.MINUTES);
            if (existingId == null) {
                Map<String,Object> payload = new LinkedHashMap<>(patch);
                if (canonicalIncident != null) payload.put("incidentId", canonicalIncident.toString());
                payload.putIfAbsent("causeStatus", "UNCONFIRMED");
                payload.putIfAbsent("result", "UNKNOWN");
                validateDraftPayload(payload, false);
                UUID id = UUID.randomUUID();
                jdbcTemplate.update("""
                        INSERT INTO maintenance_drafts(id,user_id,session_id,incident_id,payload,version,state,expires_at,created_at,updated_at,is_current)
                        VALUES (?,?,?,?,?::jsonb,0,'PENDING',?,?,?,?)
                        """, id, user, sessionId, canonicalIncident, json(payload), Timestamp.from(expires), Timestamp.from(now), Timestamp.from(now), canonicalIncident != null);
                return draft(id);
            }

            DraftCurrent current = draftCurrent(existingId, user, false);
            if (expectedVersion != null && current.version() != expectedVersion)
                throw ApiException.conflict("維修草稿已變更，請重新核對後再修改。");
            if (current.recordId() != null) throw ApiException.conflict("正式紀錄已建立，請先完成原提交，不可修改。");
            if (current.expiresAt().isBefore(now)) throw ApiException.conflict("案件已有逾期草稿，請回工作台開啟維修成果恢復原內容。");
            // 工作台長效草稿不因聊天修改而縮短為 30 分鐘。
            Instant nextExpiry = current.expiresAt().isAfter(expires) ? current.expiresAt() : expires;
            Map<String,Object> payload = new LinkedHashMap<>(readMap(current.payload()));
            Object priorResult = payload.get("result");
            Object priorCauseStatus = payload.get("causeStatus");
            Object priorCause = payload.get("confirmedCause");
            payload.putAll(patch);
            if (canonicalIncident != null) payload.put("incidentId", canonicalIncident.toString());
            validateDraftPayload(payload, false);
            UUID linkedIncident = parseUuid(payload.get("incidentId"));
            if (linkedIncident != null) verifyIncidentEquipment(linkedIncident, equipmentId(text(payload.get("equipmentCode"))));
            jdbcTemplate.update("""
                    UPDATE maintenance_drafts
                       SET session_id=COALESCE(?,session_id),incident_id=?,payload=?::jsonb,version=version+1,
                           expires_at=?,updated_at=?,is_current=CASE WHEN ?::uuid IS NOT NULL THEN true ELSE is_current END,
                           result_acknowledged=CASE WHEN ? THEN false ELSE result_acknowledged END,
                           cause_acknowledged=CASE WHEN ? THEN false ELSE cause_acknowledged END
                     WHERE id=? AND user_id=? AND state='PENDING'
                    """, sessionId, linkedIncident, json(payload), Timestamp.from(nextExpiry), Timestamp.from(now), linkedIncident,
                    !java.util.Objects.equals(priorResult,payload.get("result")),
                    !java.util.Objects.equals(priorCauseStatus,payload.get("causeStatus")) || !java.util.Objects.equals(priorCause,payload.get("confirmedCause")),
                    existingId, user);
            return draft(existingId);
        });
    }


    public ApiDtos.MaintenanceDraftResponse patchDraft(UUID id, int version, Map<String, Object> changes,
                                                        Authentication authentication) {
        return patchDraft(id, version, changes, null, authentication);
    }

    public ApiDtos.MaintenanceDraftResponse patchDraft(UUID id, int version, Map<String, Object> changes,
            Map<String, Boolean> acknowledgements, Authentication authentication) {
        UUID user = userId(authentication.getName());
        return transactionTemplate.execute(status -> {
            // 先鎖案件再鎖草稿，與 MCP 寫入及工作台建立使用同一順序。
            if (changes == null) throw ApiException.invalid("payload 不可為空。");
            DraftCurrent initial = draftCurrent(id, user, false);
            UUID priorIncident = parseUuid(readMap(initial.payload()).get("incidentId"));
            UUID nextIncident = changes.containsKey("incidentId") ? parseUuid(changes.get("incidentId")) : priorIncident;
            if (priorIncident != null && !priorIncident.equals(nextIncident))
                throw ApiException.conflict("已關聯案件的草稿不得改綁或解除關聯。");
            if (nextIncident != null) {
                String incidentState = jdbcTemplate.query("SELECT status FROM maintenance_incidents WHERE id=? FOR UPDATE",
                        rs -> rs.next() ? rs.getString(1) : null, nextIncident);
                if (incidentState == null) throw ApiException.notFound("找不到指定維修事件。");
                if ("CLOSED".equals(incidentState)) throw ApiException.conflict("已結案事件不可修改草稿。");
            }
            DraftCurrent current = draftCurrent(id, user, true);
            if (current.recordId() != null) throw ApiException.conflict("正式紀錄已建立，請先完成原提交，不可修改。");
            if (!"PENDING".equals(current.state()) || current.expiresAt().isBefore(Instant.now())) throw ApiException.conflict("草稿已失效或已完成。");
            if (current.version() != version) throw ApiException.conflict("草稿版本已更新，請重新載入。");
            validateDraftPayload(changes, true);
            Map<String, Object> merged = new LinkedHashMap<>(readMap(current.payload()));
            merged.putAll(changes);
            validateDraftPayload(merged, false);
            UUID linkedIncident = parseUuid(merged.get("incidentId"));
            if (linkedIncident != null) verifyIncidentEquipment(linkedIncident, equipmentId(text(merged.get("equipmentCode"))));
            Map<String, Object> previous = readMap(current.payload());
            if (linkedIncident != null && (priorIncident == null || !current.isCurrent())) {
                UUID canonical = jdbcTemplate.query("SELECT id FROM maintenance_drafts WHERE user_id=? AND incident_id=? AND state='PENDING' AND is_current AND id<>?",
                        rs -> rs.next() ? rs.getObject(1, UUID.class) : null, user, linkedIncident, id);
                if (canonical != null) throw ApiException.conflict("此事件已有目前草稿；請先比較舊草稿差異後再採用。");
            }
            boolean resultChanged = !java.util.Objects.equals(previous.get("result"), merged.get("result"));
            boolean causeChanged = !java.util.Objects.equals(previous.get("causeStatus"), merged.get("causeStatus"))
                    || !java.util.Objects.equals(previous.get("confirmedCause"), merged.get("confirmedCause"));
            boolean resultAcknowledged = acknowledgements != null && acknowledgements.containsKey("resultAcknowledged")
                    ? Boolean.TRUE.equals(acknowledgements.get("resultAcknowledged")) : !resultChanged && current.resultAcknowledged();
            boolean causeAcknowledged = acknowledgements != null && acknowledgements.containsKey("causeAcknowledged")
                    ? Boolean.TRUE.equals(acknowledgements.get("causeAcknowledged")) : !causeChanged && current.causeAcknowledged();
            Instant now = Instant.now();
            Instant renewed = now.plus(properties.getMaintenance().getDraftExpiryMinutes(), ChronoUnit.MINUTES);
            Instant expires = current.expiresAt().isAfter(renewed) ? current.expiresAt() : renewed;
            int changed = jdbcTemplate.update("""
                    UPDATE maintenance_drafts
                       SET payload=?::jsonb,incident_id=?,version=version+1,expires_at=?,updated_at=?,
                           result_acknowledged=?,cause_acknowledged=?,is_current=CASE WHEN ?::uuid IS NOT NULL THEN true ELSE is_current END
                     WHERE id=? AND user_id=? AND version=? AND state='PENDING'
                    """, json(merged), linkedIncident, Timestamp.from(expires), Timestamp.from(now), resultAcknowledged,
                    causeAcknowledged, linkedIncident, id, user, version);
            if (changed != 1) throw ApiException.conflict("草稿版本已更新，請重新載入。");
            return draft(id);
        });
    }

    public void deleteDraft(UUID id, Authentication authentication) {
        UUID user = userId(authentication.getName());
        int updated = jdbcTemplate.update("UPDATE maintenance_drafts SET state='CANCELLED',confirmation_hash=NULL WHERE id=? AND user_id=? AND state='PENDING' AND record_id IS NULL",
                id, user);
        if (updated == 0) {
            Integer exists = jdbcTemplate.queryForObject("SELECT count(*) FROM maintenance_drafts WHERE id=? AND user_id=?", Integer.class, id, user);
            if (exists == null || exists == 0) throw ApiException.notFound("找不到此使用者的維修草稿。");
            throw ApiException.conflict("草稿已失效或已完成。");
        }
    }

    public ApiDtos.MaintenanceDraftResponse draft(UUID id) { return draft(id, null); }

    public ApiDtos.MaintenanceDraftResponse draft(UUID id, UUID owner) {
        List<ApiDtos.MaintenanceDraftResponse> rows = jdbcTemplate.query("""
                SELECT id,version,state,payload,expires_at,origin,updated_at,is_current,result_acknowledged,
                       cause_acknowledged,record_id,
                       (SELECT count(*) FROM maintenance_drafts alt WHERE alt.user_id=maintenance_drafts.user_id
                         AND alt.incident_id=maintenance_drafts.incident_id AND alt.id<>maintenance_drafts.id
                         AND alt.state='PENDING' AND NOT alt.is_current) AS legacy_conflict_count
                  FROM maintenance_drafts WHERE id=? AND (?::uuid IS NULL OR user_id=?)
                """, (rs, row) -> {
            Map<String, Object> payload = readMap(rs.getString("payload"));
            int conflictCount = rs.getInt("legacy_conflict_count");
            List<String> missing = new ArrayList<>(missingFields(payload, rs.getBoolean("result_acknowledged"), rs.getBoolean("cause_acknowledged")));
            if (conflictCount > 0) missing.add("legacyDraftConflict");
            return new ApiDtos.MaintenanceDraftResponse(rs.getObject("id", UUID.class), rs.getInt("version"),
                    rs.getString("state"), payload, missing, rs.getTimestamp("expires_at").toInstant(), rs.getString("origin"),
                    instant(rs, "updated_at"), rs.getBoolean("is_current"), rs.getBoolean("result_acknowledged"),
                    rs.getBoolean("cause_acknowledged"), rs.getObject("record_id", UUID.class), conflictCount);
        }, id, owner, owner);
        if (rows.isEmpty()) throw ApiException.notFound("找不到維修草稿。");
        return rows.getFirst();
    }

    public ApiDtos.MaintenanceDraftResponse getDraft(UUID id, Authentication authentication) {
        return draft(id, userId(authentication.getName()));
    }

    public ApiDtos.MaintenanceDraftResponse bindDraftIncident(UUID id, int version, UUID incidentId,
            Authentication authentication) {
        UUID owner = userId(authentication.getName());
        if (incidentId == null) throw ApiException.invalid("請選擇要關聯的維修事件。");
        return transactionTemplate.execute(status -> {
            jdbcTemplate.queryForObject("SELECT id FROM maintenance_incidents WHERE id=? FOR UPDATE", UUID.class, incidentId);
            DraftCurrent current = draftCurrent(id, owner, true);
            if (current.recordId() != null) throw ApiException.conflict("正式紀錄已建立，不可變更案件。");
            if (!"PENDING".equals(current.state()) || current.expiresAt().isBefore(Instant.now()))
                throw ApiException.conflict("草稿已失效或已完成。");
            if (current.version() != version) throw ApiException.conflict("草稿版本已更新，請重新載入。");
            Map<String, Object> payload = readMap(current.payload());
            UUID alreadyBound = parseUuid(payload.get("incidentId"));
            if (incidentId.equals(alreadyBound)) return draft(id, owner);
            if (alreadyBound != null) throw ApiException.conflict("此草稿已關聯其他維修事件。");

            List<BindIncidentTarget> targets = jdbcTemplate.query("""
                    SELECT i.status,e.code AS equipment_code
                      FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id
                     WHERE i.id=? FOR UPDATE OF i
                    """, (rs, row) -> new BindIncidentTarget(rs.getString("status"), rs.getString("equipment_code")), incidentId);
            if (targets.isEmpty()) throw ApiException.notFound("找不到指定維修事件。");
            BindIncidentTarget target = targets.getFirst();
            if ("CLOSED".equals(target.status())) throw ApiException.conflict("已結案事件不可綁定新的維修草稿。");
            if (!java.util.Objects.equals(text(payload.get("equipmentCode")), target.equipmentCode()))
                throw ApiException.invalid("草稿設備與維修事件不符，無法綁定。");
            UUID canonical = jdbcTemplate.query("""
                    SELECT id FROM maintenance_drafts WHERE user_id=? AND incident_id=? AND state='PENDING' AND is_current AND id<>?
                    """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, owner, incidentId, id);
            if (canonical != null) throw ApiException.conflict("此事件已有目前草稿；請先比較兩份草稿，再選擇要保留的內容。");
            return patchDraft(id, version, Map.of("incidentId", incidentId.toString()),
                    Map.of("resultAcknowledged", current.resultAcknowledged(), "causeAcknowledged", current.causeAcknowledged()), authentication);
        });
    }

    public List<ApiDtos.MaintenanceDraftAlternateResponse> draftAlternates(UUID id, Authentication authentication) {
        UUID owner = userId(authentication.getName());
        DraftCurrent canonical = draftCurrent(id, owner, false);
        UUID incidentId = parseUuid(readMap(canonical.payload()).get("incidentId"));
        UUID sessionId = jdbcTemplate.query("SELECT session_id FROM maintenance_drafts WHERE id=? AND user_id=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, id, owner);
        return jdbcTemplate.query("""
                SELECT id,version,state,origin,payload,updated_at,result_acknowledged,cause_acknowledged,record_id
                  FROM maintenance_drafts
                 WHERE user_id=? AND id<>? AND state='PENDING'
                   AND ((?::uuid IS NOT NULL AND incident_id=?) OR (?::uuid IS NOT NULL AND incident_id IS NULL AND session_id=?))
                 ORDER BY updated_at DESC,id
                """, (rs, row) -> new ApiDtos.MaintenanceDraftAlternateResponse(rs.getObject("id", UUID.class),
                rs.getInt("version"), rs.getString("state"), rs.getString("origin"), readMap(rs.getString("payload")),
                instant(rs, "updated_at"), rs.getBoolean("result_acknowledged"), rs.getBoolean("cause_acknowledged"),
                rs.getObject("record_id", UUID.class)), owner, id, incidentId, incidentId, sessionId, sessionId);
    }

    public ApiDtos.MaintenanceDraftResponse reconcileDraft(UUID id, int version, UUID alternateId, int alternateVersion,
            Map<String, Object> selectedPayload, Map<String, Boolean> acknowledgements, Authentication authentication) {
        UUID owner = userId(authentication.getName());
        return transactionTemplate.execute(status -> {
            DraftCurrent canonical = draftCurrent(id, owner, true);
            if (!"PENDING".equals(canonical.state()) || !canonical.isCurrent() || canonical.recordId() != null)
                throw ApiException.conflict("目前草稿已提交或不可採用舊版本。");
            if (canonical.version() != version) throw ApiException.conflict("目前草稿版本已更新，請重新載入。");
            List<DraftAlternateRow> alternatives = jdbcTemplate.query("""
                    SELECT user_id,incident_id,session_id,version,state,record_id,payload
                      FROM maintenance_drafts WHERE id=? FOR UPDATE
                    """, (rs, row) -> new DraftAlternateRow(rs.getObject("user_id", UUID.class),
                    rs.getObject("incident_id", UUID.class), rs.getObject("session_id", UUID.class), rs.getInt("version"),
                    rs.getString("state"), rs.getObject("record_id", UUID.class), readMap(rs.getString("payload"))), alternateId);
            if (alternatives.isEmpty()) throw ApiException.notFound("找不到待比較的草稿。");
            DraftAlternateRow alternate = alternatives.getFirst();
            if (!owner.equals(alternate.userId())) throw ApiException.notFound("找不到此使用者的待比較草稿。");
            if (!"PENDING".equals(alternate.state()) || alternate.version() != alternateVersion)
                throw ApiException.conflict("待比較草稿已更新或已處理，請重新載入。");
            if (alternate.recordId() != null) throw ApiException.conflict("此舊草稿已建立正式紀錄，需先恢復原紀錄，不可合併。");
            Map<String, Object> currentPayload = readMap(canonical.payload());
            UUID incidentId = parseUuid(currentPayload.get("incidentId"));
            UUID sessionId = jdbcTemplate.query("SELECT session_id FROM maintenance_drafts WHERE id=? AND user_id=?",
                    rs -> rs.next() ? rs.getObject(1, UUID.class) : null, id, owner);
            boolean sameIncident = incidentId != null && incidentId.equals(alternate.incidentId());
            boolean sameUnboundSession = alternate.incidentId() == null && sessionId != null && sessionId.equals(alternate.sessionId());
            if (!sameIncident && !sameUnboundSession) throw ApiException.conflict("兩份草稿的維修事件或對話不同，不能合併。");
            if (selectedPayload == null) throw ApiException.invalid("請提供使用者核對後的草稿內容。");
            validateDraftPayload(selectedPayload, true);
            Map<String, Object> reconciled = new LinkedHashMap<>(selectedPayload);
            reconciled.put("incidentId", incidentId.toString());
            if (!java.util.Objects.equals(text(reconciled.get("equipmentCode")), text(currentPayload.get("equipmentCode"))))
                throw ApiException.invalid("草稿設備必須與維修事件相符。");
            validateDraftPayload(reconciled, false);
            boolean resultAck = acknowledgements != null && Boolean.TRUE.equals(acknowledgements.get("resultAcknowledged"));
            boolean causeAck = acknowledgements != null && Boolean.TRUE.equals(acknowledgements.get("causeAcknowledged"));
            Instant now = Instant.now();
            int changed = jdbcTemplate.update("""
                    UPDATE maintenance_drafts SET payload=?::jsonb,version=version+1,updated_at=?,
                           result_acknowledged=?,cause_acknowledged=? WHERE id=? AND user_id=? AND version=? AND state='PENDING'
                    """, json(reconciled), Timestamp.from(now), resultAck, causeAck, id, owner, version);
            if (changed != 1) throw ApiException.conflict("目前草稿版本已更新，請重新載入。");
            int cancelled = jdbcTemplate.update("UPDATE maintenance_drafts SET state='CANCELLED',is_current=false,confirmation_hash=NULL WHERE id=? AND user_id=? AND version=? AND state='PENDING' AND record_id IS NULL",
                    alternateId, owner, alternateVersion);
            if (cancelled != 1) throw ApiException.conflict("待比較草稿已更新，請重新載入。");
            return draft(id, owner);
        });
    }

    public ApiDtos.MaintenanceConfirmationResponse confirmationStatus(UUID id, Authentication authentication) {
        UUID owner = userId(authentication.getName());
        DraftFull draft = draftFull(id, owner, false);
        ApiDtos.MaintenanceRecordResponse record = draft.recordId() == null ? null : record(draft.recordId());
        UUID incidentId = record == null ? parseUuid(readMap(draft.payload()).get("incidentId")) : record.incidentId();
        String incidentStatus = incidentId == null ? null : jdbcTemplate.query("SELECT status FROM maintenance_incidents WHERE id=?",
                rs -> rs.next() ? rs.getString(1) : null, incidentId);
        boolean feedbackRequired = readMap(draft.payload()).get("feedback") instanceof Map<?, ?> feedback
                && (feedback.get("helpful") != null || nonBlank(text(feedback.get("comment"))));
        boolean feedbackComplete = !feedbackRequired || (draft.recordId() != null && feedbackIdForDraft(draft) != null);
        boolean statusComplete = record == null || !"RESOLVED".equals(record.result())
                || hasCompletedRecordDisposition(record);
        String phase = "CONFIRMED".equals(draft.state()) && feedbackComplete && statusComplete ? "COMPLETE"
                : draft.recordId() != null ? "INCOMPLETE" : "NOT_SUBMITTED";
        String message = "COMPLETE".equals(phase) ? (record != null && hasDeferredResolution(record)
                ? "原正式紀錄已保留；案件或工作來源已更新，維持維修中，請確認新一輪成果。" : "維修紀錄已確認並完成。")
                : draft.recordId() != null ? "維修紀錄已建立，仍有後續步驟待完成。" : "維修紀錄尚未送出。";
        return new ApiDtos.MaintenanceConfirmationResponse(id, phase, record, incidentId, incidentStatus,
                feedbackComplete, statusComplete, message, !"COMPLETE".equals(phase));
    }

    public boolean hasUnreviewedReportSources(UUID incidentId) {
        return !reviewableReportSources(incidentId).isEmpty();
    }

    public boolean hasDeferredResolution(ApiDtos.MaintenanceRecordResponse record) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM maintenance_activity WHERE incident_id=?
                  AND kind='SUBMISSION_RECOVERED' AND payload->>'recordId'=? AND payload->>'statusOutcome'='REVIEW_REQUIRED')
                """,Boolean.class,record.incidentId(),record.id().toString()));
    }

    public boolean hasCompletedRecordDisposition(ApiDtos.MaintenanceRecordResponse record) {
        return hasResolvedRecord(record) || hasDeferredResolution(record);
    }

    // 已完成的歷史紀錄不因後續重新開工而變成未提交。
    public boolean hasResolvedRecord(ApiDtos.MaintenanceRecordResponse record) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM maintenance_activity
                 WHERE incident_id=? AND kind='STATE_CHANGE' AND payload->>'to'='RESOLVED'
                   AND (payload->>'recordId'=? OR
                        (NOT jsonb_exists(payload,'recordId') AND occurred_at>=?
                         AND NOT EXISTS (SELECT 1 FROM maintenance_records newer
                          WHERE newer.incident_id=? AND newer.confirmed_at>? AND newer.confirmed_at<=maintenance_activity.occurred_at))))
                """, Boolean.class, record.incidentId(), record.id().toString(), Timestamp.from(record.confirmedAt()),
                record.incidentId(), Timestamp.from(record.confirmedAt())));
    }

    private ApiDtos.IncidentResponse incident(UUID id) {
        List<ApiDtos.IncidentResponse> rows = jdbcTemplate.query("""
                SELECT i.id,i.incident_no,e.code AS equipment_code,e.name AS equipment_name,em.code AS model_code,
                       i.status,i.version,i.cause_status,i.confirmed_cause,i.opened_at,i.resolved_at,i.closed_at,i.started_at,
                       COALESCE(u.username,deleted.username) AS assigned_user_name,
                       GREATEST(i.opened_at,COALESCE(i.started_at,i.opened_at),
                         COALESCE((SELECT max(a.occurred_at) FROM maintenance_activity a WHERE a.incident_id=i.id),i.opened_at),
                         COALESCE((SELECT max(r.confirmed_at) FROM maintenance_records r WHERE r.incident_id=i.id),i.opened_at)) AS updated_at
                  FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id
                  JOIN equipment_models em ON em.id=e.model_id LEFT JOIN app_users u ON u.id=i.assigned_user_id
                  LEFT JOIN deleted_user_references ref ON ref.table_name='maintenance_incidents' AND ref.column_name='assigned_user_id' AND ref.row_id=i.id
                  LEFT JOIN deleted_user_accounts deleted ON deleted.id=ref.deleted_user_id WHERE i.id=?
                """, (rs, row) -> new ApiDtos.IncidentResponse(rs.getObject("id", UUID.class), rs.getString("incident_no"),
                rs.getString("equipment_code"), rs.getString("status"), rs.getInt("version"), incidentAlarmIds(id),
                rs.getString("cause_status"), rs.getString("confirmed_cause"), instant(rs, "opened_at"), instant(rs, "resolved_at"),
                instant(rs, "closed_at"), instant(rs, "started_at"), rs.getString("equipment_name"), rs.getString("model_code"),
                rs.getString("assigned_user_name"), instant(rs, "updated_at")), id);
        if (rows.isEmpty()) throw ApiException.notFound("找不到指定維修事件。");
        return rows.getFirst();
    }

    private ApiDtos.MaintenanceRecordResponse record(UUID id) {
        List<ApiDtos.MaintenanceRecordResponse> rows = jdbcTemplate.query("""
                SELECT r.id,r.record_no,r.incident_id,e.code AS equipment_code,r.cause_status,r.confirmed_cause,r.action_taken,
                       r.result,r.started_at,r.finished_at,r.downtime_minutes,r.confirmed_at,r.report_notes,COALESCE(u.username,deleted.username) AS confirmed_by
                  FROM maintenance_records r JOIN equipment e ON e.id=r.equipment_id
                  LEFT JOIN app_users u ON u.id=r.created_by
                  LEFT JOIN deleted_user_references ref ON ref.table_name='maintenance_records' AND ref.column_name='created_by' AND ref.row_id=r.id
                  LEFT JOIN deleted_user_accounts deleted ON deleted.id=ref.deleted_user_id WHERE r.id=?
                """, (rs, row) -> new ApiDtos.MaintenanceRecordResponse(rs.getObject("id", UUID.class),rs.getString("record_no"),
                rs.getObject("incident_id", UUID.class),rs.getString("equipment_code"),rs.getString("cause_status"),
                rs.getString("confirmed_cause"),rs.getString("report_notes") == null ? actionTaken(rs.getString("action_taken")) : rs.getString("action_taken"),rs.getString("result"),instant(rs,"started_at"),
                instant(rs,"finished_at"),(Integer) rs.getObject("downtime_minutes"),instant(rs,"confirmed_at"),recordAlarmIds(id),
                rs.getString("report_notes") == null ? notes(rs.getString("action_taken")) : rs.getString("report_notes"),rs.getString("confirmed_by")), id);
        if (rows.isEmpty()) throw ApiException.notFound("找不到指定維修紀錄。");
        return rows.getFirst();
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
        // 依既定需求，若有起訖且填寫停機分鐘數，須與完整分鐘差值相同。
        if (request.startedAt() != null && request.finishedAt() != null && request.downtimeMinutes() != null
                && java.time.Duration.between(request.startedAt(), request.finishedAt()).toMinutes() != request.downtimeMinutes())
            throw ApiException.invalid("停機分鐘數須與起訖時間差一致（取完整分鐘）。");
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
        parseDowntimeMinutes(payload.get("downtimeMinutes"));
        parsePayloadInstant(payload.get("startedAt"));
        parsePayloadInstant(payload.get("finishedAt"));
        Object equipment = payload.get("equipmentCode");
        if (equipment != null) validateEquipment(equipment.toString());
        Object causeState = payload.get("causeStatus");
        if (causeState != null) {
            if (!CAUSE_STATES.contains(causeState.toString())) throw ApiException.invalid("causeStatus 格式不正確。");
            String cause = payload.get("confirmedCause") == null ? null : payload.get("confirmedCause").toString();
            if (cause != null && cause.length() > 4000) throw ApiException.invalid("confirmedCause 不可超過 4,000 字元。");
        }
        Object result = payload.get("result");
        if (result != null && !RECORD_RESULTS.contains(result.toString())) throw ApiException.invalid("result 格式不正確。");
        Object action = payload.get("actionTaken");
        if (action != null && (action.toString().length() > 10000)) throw ApiException.invalid("actionTaken 不可超過 10,000 字元。");
        Object notes = payload.get("notes");
        if (notes != null && notes.toString().length() > 4000) throw ApiException.invalid("補充紀錄不可超過 4,000 字元。");
        Object sources = payload.get("sourceActivityIds");
        if (sources != null) {
            if (!(sources instanceof List<?> ids) || ids.size() > 10000) throw ApiException.invalid("工作紀錄來源格式不正確。");
            for (Object source : ids) if (parseUuid(source) == null) throw ApiException.invalid("工作紀錄來源不得為空。");
        }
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
        return missingFields(payload, true, true);
    }

    private List<String> missingFields(Map<String, Object> payload, boolean resultAcknowledged, boolean causeAcknowledged) {
        List<String> missing = new ArrayList<>();
        for (String field : List.of("equipmentCode", "incidentId", "causeStatus", "actionTaken")) {
            Object value = payload.get(field);
            if (value == null || value.toString().isBlank()) missing.add(field);
        }
        if (payload.get("actionTaken") != null && payload.get("actionTaken").toString().trim().length() < 2) missing.add("actionTaken");
        if (!payload.containsKey("result") || !resultAcknowledged) missing.add("result");
        if (!causeAcknowledged && !missing.contains("causeStatus")) missing.add("causeStatus");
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
        for (UUID occurrence : occurrences.stream().sorted().toList()) {
            UUID eventId = faultEventId(occurrence);
            UUID existingIncident = jdbcTemplate.query("SELECT incident_id FROM fault_events WHERE id=? FOR UPDATE",
                    rs -> rs.next() ? rs.getObject(1, UUID.class) : null, eventId);
            if (existingIncident != null && !existingIncident.equals(incidentId)) throw ApiException.conflict("警報已關聯至其他事件。");
            if (equipmentId != null && !equipmentId.equals(jdbcTemplate.queryForObject("SELECT equipment_id FROM fault_events WHERE id=?", UUID.class,eventId)))
                throw ApiException.invalid("警報與案件設備不一致。");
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
        if (request.recordId() != null && request.incidentId() != null
                && !request.incidentId().equals(record(request.recordId()).incidentId()))
            throw ApiException.invalid("回饋的正式維修紀錄與案件不一致。");
    }

    private DraftCurrent draftCurrent(UUID id, UUID owner, boolean lock) {
        String sql = "SELECT version,state,expires_at,payload,origin,is_current,result_acknowledged,cause_acknowledged,record_id FROM maintenance_drafts WHERE id=? AND user_id=?" + (lock ? " FOR UPDATE" : "");
        DraftCurrent row = jdbcTemplate.query(sql, rs -> rs.next() ? new DraftCurrent(rs.getInt("version"), rs.getString("state"),
                rs.getTimestamp("expires_at").toInstant(), rs.getString("payload"), rs.getString("origin"),rs.getBoolean("is_current"),
                rs.getBoolean("result_acknowledged"),rs.getBoolean("cause_acknowledged"),rs.getObject("record_id", UUID.class)) : null, id, owner);
        if (row == null) throw ApiException.notFound("找不到此使用者的維修草稿。");
        return row;
    }

    private Map<String, Object> readMap(String json) {
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception exception) { return Map.of(); }
    }

    private Map<String, Object> readOptionalMap(String json) {
        return json == null ? null : readMap(json);
    }

    private List<Map<String, Object>> readListOfMaps(String json) {
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception exception) { return List.of(); }
    }

    private UUID findIncidentReference(String value) {
        if (value == null || value.isBlank() || value.length() > 64) throw ApiException.notFound("找不到指定維修事件。");
        UUID id = null;
        try { id = UUID.fromString(value); } catch (IllegalArgumentException ignored) { }
        UUID resolved = id;
        UUID found = jdbcTemplate.query("SELECT id FROM maintenance_incidents WHERE (?::uuid IS NOT NULL AND id=?) OR lower(incident_no)=lower(?)",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, resolved, resolved, value.trim());
        if (found == null) throw ApiException.notFound("找不到指定維修事件。");
        return found;
    }

    private UUID findRecordReference(String value) {
        if (value == null || value.isBlank() || value.length() > 64) throw ApiException.notFound("找不到指定正式維修紀錄。");
        UUID id = null;
        try { id = UUID.fromString(value); } catch (IllegalArgumentException ignored) { }
        UUID resolved = id;
        UUID found = jdbcTemplate.query("SELECT id FROM maintenance_records WHERE (?::uuid IS NOT NULL AND id=?) OR lower(record_no)=lower(?)",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, resolved, resolved, value.trim());
        if (found == null) throw ApiException.notFound("找不到指定正式維修紀錄。");
        return found;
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
                rs.getString("actor"), rs.getTimestamp("occurred_at").toInstant(), readMap(rs.getString("payload")),
                rs.getObject("client_event_id", UUID.class));
    }

    private ApiDtos.MaintenanceActivityResponse activity(UUID id) {
        List<ApiDtos.MaintenanceActivityResponse> rows = jdbcTemplate.query("""
                SELECT a.id,a.kind,COALESCE(u.username,a.actor_username_snapshot,'已刪除帳號') AS actor,a.occurred_at,a.payload,a.client_event_id
                  FROM maintenance_activity a LEFT JOIN app_users u ON u.id=a.actor_user_id WHERE a.id=?
                """, activityMapper(), id);
        if (rows.isEmpty()) throw ApiException.notFound("找不到維修工作紀錄。");
        return rows.getFirst();
    }

    private ApiDtos.MaintenanceActivityResponse activityByClientId(UUID incidentId, UUID clientEventId) {
        List<ApiDtos.MaintenanceActivityResponse> rows = jdbcTemplate.query("""
                SELECT a.id,a.kind,COALESCE(u.username,a.actor_username_snapshot,'已刪除帳號') AS actor,a.occurred_at,a.payload,a.client_event_id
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
    private record DraftCurrent(int version,String state,Instant expiresAt,String payload,String origin,boolean isCurrent,
                                boolean resultAcknowledged,boolean causeAcknowledged,UUID recordId) { }
    private record BindIncidentTarget(String status,String equipmentCode) { }
    private record DraftAlternateRow(UUID userId,UUID incidentId,UUID sessionId,int version,String state,UUID recordId,
                                     Map<String,Object> payload) { }
    private record WorkspaceIncident(String status,String equipmentCode,String causeStatus,String confirmedCause) { }
    private record WorkspacePrefillActivity(UUID id,String kind,String content) { }
    private record DraftPrepareResult(String token,boolean expired) { }
    private record DraftFull(UUID id,UUID userId,int version,String state,Instant expiresAt,String payload,
                             String confirmationHash,UUID recordId) { }
}
