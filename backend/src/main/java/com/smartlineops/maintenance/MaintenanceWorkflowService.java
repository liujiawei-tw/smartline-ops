package com.smartlineops.maintenance;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.monitoring.MonitoringService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Maintenance workflow orchestration: one compact read model and guarded write entry points. */
@Service
@RequiredArgsConstructor
public class MaintenanceWorkflowService {
    private static final Duration FRESH_FOR = Duration.ofSeconds(15);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final MaintenanceService maintenance;
    private final MaintenanceControlService controlService;
    private final MonitoringService monitoring;
    private final ObjectMapper objectMapper;

    public RequestResponse request(RequestCreate request, Authentication authentication) {
        requireRole(authentication, "OPERATOR", "ENGINEER", "ADMIN");
        if (request == null || request.clientRequestId() == null) throw ApiException.invalid("clientRequestId 必填。請保留此請求編號以安全重試。");
        String equipmentCode = clean(request.equipmentCode());
        if (equipmentCode == null || equipmentCode.length() > 64) throw ApiException.invalid("請選擇有效設備。");
        String description = clean(request.description());
        if (description != null && description.length() > 4000) throw ApiException.invalid("報修內容不可超過 4,000 字元。");
        UUID actor = userId(authentication);

        try {
            return transactions.execute(status -> requestInTransaction(request, authentication, actor, equipmentCode, description));
        } catch (DataIntegrityViolationException duplicate) {
            RequestResponse existing = priorRequest(actor, request.clientRequestId(), equipmentCode, description, request.incidentId());
            if (existing != null) return existing;
            throw duplicate;
        }
    }

    private RequestResponse requestInTransaction(RequestCreate request, Authentication authentication, UUID actor,
            String equipmentCode, String description) {
        // 同一 actor/request 的案件與待核對回報共用冪等鎖，避免跨儲存路徑重複寫入。
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",
                rs -> null, actor + ":" + request.clientRequestId());
        RequestResponse prior = priorRequest(actor, request.clientRequestId(), equipmentCode, description, request.incidentId());
        if (prior != null) return prior;
        RequestResponse pending = priorPending(actor, request.clientRequestId(), equipmentCode, description, request.incidentId());
        if (pending != null) return pending;

        UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=? FOR UPDATE",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, equipmentCode);
        if (equipmentId == null) throw ApiException.notFound("找不到指定設備。");
        List<IncidentCandidate> candidates = activeIncidents(equipmentId);
        List<AlarmReference> active = activeAlarms(equipmentId);
        if (active.isEmpty() && description == null) throw ApiException.invalid("目前沒有作用中警報，請補充現場觀察或報修內容。");
        IncidentCandidate selected = null;
        if (request.incidentId() != null) {
            selected = candidates.stream().filter(value -> value.id().equals(request.incidentId())).findFirst().orElse(null);
            if (selected == null) {
                Integer sameEquipment = jdbc.queryForObject("SELECT count(*) FROM maintenance_incidents WHERE id=? AND equipment_id=?",
                        Integer.class, request.incidentId(), equipmentId);
                if (sameEquipment == null || sameEquipment == 0) throw ApiException.invalid("所選維修事件與設備不符。");
                throw ApiException.conflict("已結案事件不能追加報修內容；若故障復發，請建立新事件。");
            }
        } else if (candidates.size() == 1) {
            selected = candidates.getFirst();
        } else if (candidates.size() > 1) {
            // 不把原始觀察塞進任意案件，保留完整設備層回報與候選快照。
            UUID pendingId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO pending_equipment_reports(id,equipment_id,actor_user_id,actor_name,source_role,client_request_id,
                        description,active_occurrence_ids,candidate_incident_ids,reported_at)
                    VALUES (?,?,?,?,?,?,?,?::jsonb,?::jsonb,?)
                    """, pendingId, equipmentId, actor, authentication.getName(), role(authentication), request.clientRequestId(),
                    description, json(active.stream().map(value -> value.occurrenceId().toString()).toList()),
                    json(candidates.stream().map(value -> value.id().toString()).toList()), Timestamp.from(Instant.now()));
            return new RequestResponse(null, false, null, List.of(), pendingId);
        }

        boolean created = false;
        UUID incidentId;
        if (selected == null) {
            incidentId = createUnassignedIncident(equipmentId, equipmentCode, active, actor);
            created = true;
        } else {
            // 現場觀察不是工程師對新警報維修範圍的確認。
            incidentId = selected.id();
        }

        UUID activityId = UUID.randomUUID();
        Instant now = Instant.now();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("equipmentCode", equipmentCode);
        payload.put("sourceRole", role(authentication));
        payload.put("requestKind", created ? "NEW_INCIDENT" : "FOLLOW_UP");
        payload.put("requestedIncidentId", request.incidentId() == null ? "" : request.incidentId().toString());
        payload.put("activeOccurrenceIds", active.stream().map(value -> value.occurrenceId().toString()).toList());
        if (description != null) payload.put("description", description);
        jdbc.update("""
                INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,client_event_id,occurred_at,payload)
                VALUES (?,?,?,'REPORT_REQUESTED',?,?,?::jsonb)
                """, activityId, incidentId, actor, request.clientRequestId(), Timestamp.from(now), json(payload));
        return new RequestResponse(maintenance.getIncident(incidentId), created, activityId, List.of());
    }

    private RequestResponse priorRequest(UUID actor, UUID clientRequestId, String equipmentCode, String description, UUID requestedIncidentId) {
        PriorRequest prior = jdbc.query("""
                SELECT a.id,a.incident_id,a.payload::text FROM maintenance_activity a
                 WHERE a.actor_user_id=? AND a.client_event_id=? AND a.kind='REPORT_REQUESTED'
                 LIMIT 1
                """, rs -> rs.next() ? new PriorRequest(rs.getObject("id", UUID.class), rs.getObject("incident_id", UUID.class), rs.getString("payload")) : null,
                actor, clientRequestId);
        if (prior == null) return null;
        Map<String, Object> payload = jsonMap(prior.payload());
        String expectedDescription = clean(description);
        String storedDescription = clean(text(payload.get("description")));
        String storedRequestedIncident = text(payload.get("requestedIncidentId"));
        if (!equipmentCode.equals(payload.get("equipmentCode")) || !java.util.Objects.equals(expectedDescription, storedDescription)
                || !java.util.Objects.equals(requestedIncidentId == null ? "" : requestedIncidentId.toString(), storedRequestedIncident)) {
            throw ApiException.conflict("相同 clientRequestId 已用於不同報修內容；請重新載入後再送出。");
        }
        return new RequestResponse(maintenance.getIncident(prior.incidentId()), false, prior.activityId(), List.of());
    }

    private RequestResponse priorPending(UUID actor, UUID requestId, String equipmentCode, String description, UUID requestedIncidentId) {
        PendingReportRow row = jdbc.query("""
                SELECT p.id,e.code,p.actor_user_id,p.actor_name,p.source_role,p.client_request_id,p.description,
                       p.active_occurrence_ids::text,p.reported_at,p.resolved_incident_id,p.resolved_activity_id
                  FROM pending_equipment_reports p JOIN equipment e ON e.id=p.equipment_id
                 WHERE p.actor_user_id=? AND p.client_request_id=?
                """, rs -> rs.next() ? pendingRow(rs) : null, actor, requestId);
        if (row == null) return null;
        if (requestedIncidentId != null || !equipmentCode.equals(row.equipmentCode()) || !java.util.Objects.equals(description, row.description()))
            throw ApiException.conflict("相同請求已用於不同的設備回報。");
        return new RequestResponse(row.resolvedIncidentId() == null ? null : maintenance.getIncident(row.resolvedIncidentId()),
                false, row.resolvedActivityId(), List.of(), row.id());
    }

    private PendingReportRow pendingRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new PendingReportRow(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getObject("actor_user_id", UUID.class), rs.getString("actor_name"), rs.getString("source_role"),
                rs.getObject("client_request_id", UUID.class), rs.getString("description"), rs.getString("active_occurrence_ids"),
                rs.getTimestamp("reported_at").toInstant(), rs.getObject("resolved_incident_id", UUID.class), rs.getObject("resolved_activity_id", UUID.class));
    }

    public List<PendingReportView> pendingReports(Authentication authentication) {
        requireRole(authentication, "OPERATOR", "ENGINEER", "ADMIN");
        UUID actor = userId(authentication);
        boolean operator = hasRole(authentication, "OPERATOR");
        List<PendingReportRow> rows = jdbc.query("""
                SELECT p.id,e.code,p.actor_user_id,p.actor_name,p.source_role,p.client_request_id,p.description,
                       p.active_occurrence_ids::text,p.reported_at,p.resolved_incident_id,p.resolved_activity_id
                  FROM pending_equipment_reports p JOIN equipment e ON e.id=p.equipment_id
                 WHERE ((? AND p.actor_user_id=?) OR (NOT ? AND p.resolved_incident_id IS NULL))
                 ORDER BY p.reported_at,p.id
                """, (rs, n) -> pendingRow(rs), operator, actor, operator);
        return rows.stream().map(row -> new PendingReportView(row.id(), row.equipmentCode(), row.actorName(), row.description(),
                row.reportedAt(), row.resolvedIncidentId(), operator || row.resolvedIncidentId() != null ? List.of() :
                jdbc.query("""
                        SELECT i.id,i.incident_no,i.status,i.version FROM maintenance_incidents i
                          JOIN equipment e ON e.id=i.equipment_id WHERE e.code=? AND i.status<>'CLOSED'
                         ORDER BY i.opened_at,i.id
                        """, (rs,n) -> new RequestCandidate(rs.getObject("id",UUID.class),rs.getString("incident_no"),
                        rs.getString("status"),rs.getInt("version"),row.equipmentCode()), row.equipmentCode()))).toList();
    }

    public RequestResponse resolvePendingReport(UUID reportId, ResolvePendingRequest request, Authentication authentication) {
        requireRole(authentication, "ENGINEER", "ADMIN");
        if (request == null || (Boolean.TRUE.equals(request.createNew())
                ? request.incidentId() != null || request.version() != null
                : request.incidentId() == null || request.version() == null))
            throw ApiException.invalid("請選擇目前有效的維修案件，或在無候選案件時建立新事件。");
        UUID resolver = userId(authentication);
        return transactions.execute(tx -> {
            PendingReportRow row = jdbc.query("""
                    SELECT p.id,e.code,p.actor_user_id,p.actor_name,p.source_role,p.client_request_id,p.description,
                           p.active_occurrence_ids::text,p.reported_at,p.resolved_incident_id,p.resolved_activity_id
                      FROM pending_equipment_reports p JOIN equipment e ON e.id=p.equipment_id
                     WHERE p.id=? FOR UPDATE OF p
                    """, rs -> rs.next() ? pendingRow(rs) : null, reportId);
            if (row == null) throw ApiException.notFound("找不到待核對回報。");
            if (row.resolvedIncidentId() != null) {
                if (!Boolean.TRUE.equals(request.createNew()) && !request.incidentId().equals(row.resolvedIncidentId())) throw ApiException.conflict("此回報已歸屬其他案件。");
                return new RequestResponse(maintenance.getIncident(row.resolvedIncidentId()), false, row.resolvedActivityId(), List.of(), row.id());
            }
            UUID targetId;
            boolean create = Boolean.TRUE.equals(request.createNew());
            if (create) {
                UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=? FOR UPDATE",
                        rs -> rs.next() ? rs.getObject(1, UUID.class) : null,row.equipmentCode());
                if (equipmentId == null) throw ApiException.notFound("找不到設備。");
                if (!activeIncidents(equipmentId).isEmpty()) throw ApiException.conflict("設備已有新的未結案事件，請重新選擇。");
                // 原回報可能已歷時甚久，不能將新的作用中警報視為當時觀察；新案件由工程師核對。
                targetId = createUnassignedIncident(equipmentId,row.equipmentCode(),List.of(),resolver);
            } else {
                targetId = request.incidentId();
                IncidentIdentity incident = lockIncidentIdentity(targetId);
                if (!row.equipmentCode().equals(incident.equipmentCode()) || "CLOSED".equals(incident.status()) || request.version() != incident.version())
                    throw ApiException.conflict("案件已更新或與設備不符，請重新核對。");
            }
            UUID activityId = UUID.randomUUID();
            Map<String,Object> payload = new LinkedHashMap<>();
            payload.put("equipmentCode", row.equipmentCode()); payload.put("sourceRole", row.sourceRole());
            payload.put("requestKind", "PENDING_REPORT_RESOLVED"); payload.put("requestedIncidentId", "");
            payload.put("pendingReportId", row.id().toString());
            payload.put("resolvedBy", resolver.toString());
            payload.put("activeOccurrenceIds", jsonMap("{\"ids\":" + row.occurrenceJson() + "}").get("ids"));
            if (row.description() != null) payload.put("description", row.description());
            jdbc.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,actor_username_snapshot,kind,client_event_id,occurred_at,payload)
                    VALUES (?,?,(SELECT id FROM app_users WHERE id=?),?,'REPORT_REQUESTED',?,?,?::jsonb)
                    """, activityId, targetId, row.actorId(), row.actorName(), row.clientRequestId(),
                    Timestamp.from(row.reportedAt()), json(payload));
            jdbc.update("""
                    UPDATE pending_equipment_reports SET resolved_incident_id=?,resolved_activity_id=?,resolved_by=?,resolved_at=now()
                     WHERE id=?
                    """, targetId, activityId, resolver, reportId);
            return new RequestResponse(maintenance.getIncident(targetId), create, activityId, List.of(), row.id());
        });
    }

    private UUID createUnassignedIncident(UUID equipmentId, String equipmentCode, List<AlarmReference> alarms, UUID actor) {
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();
        String incidentNo = "INC-" + now.toString().replaceAll("[-:T.Z]", "").substring(0, 8) + "-" + id.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO maintenance_incidents(id,equipment_id,incident_no,status,opened_at,cause_status,assigned_user_id,version)
                VALUES (?,?,?,'OPEN',?,'UNCONFIRMED',NULL,0)
                """, id, equipmentId, incidentNo, Timestamp.from(now));
        insertStateActivity(id, actor, null, "OPEN", now, null);
        linkCurrentAlarms(id, equipmentId, alarms);
        return id;
    }

    private void linkCurrentAlarms(UUID incidentId, UUID equipmentId, List<AlarmReference> alarms) {
        Instant now = Instant.now();
        for (AlarmReference alarm : alarms) {
            UUID existing = jdbc.query("SELECT incident_id FROM fault_events WHERE id=? FOR UPDATE",
                    rs -> rs.next() ? rs.getObject(1, UUID.class) : null, alarm.id());
            if (existing != null && !existing.equals(incidentId)) {
                Integer oldClosed = jdbc.queryForObject("SELECT count(*) FROM maintenance_incidents WHERE id=? AND status='CLOSED'", Integer.class, existing);
                if (oldClosed == null || oldClosed == 0) throw ApiException.conflict("警報已關聯至其他未結案事件；請重新整理事件清單。");
            }
            jdbc.update("INSERT INTO incident_fault_events(incident_id,fault_event_id,linked_at) VALUES (?,?,?) ON CONFLICT DO NOTHING",
                    incidentId, alarm.id(), Timestamp.from(now));
            jdbc.update("UPDATE fault_events SET incident_id=? WHERE id=?", incidentId, alarm.id());
        }
    }

    private List<AlarmReference> activeAlarms(UUID equipmentId) {
        return jdbc.query("""
                SELECT f.id,f.occurrence_id FROM fault_events f
                 WHERE f.equipment_id=? AND f.status='ACTIVE' ORDER BY f.raised_at,f.occurrence_id FOR UPDATE
                """, (rs, row) -> new AlarmReference(rs.getObject("id", UUID.class), rs.getObject("occurrence_id", UUID.class)), equipmentId);
    }

    private List<IncidentCandidate> activeIncidents(UUID equipmentId) {
        return jdbc.query("""
                SELECT id,incident_no,status,version FROM maintenance_incidents
                 WHERE equipment_id=? AND status IN ('OPEN','DIAGNOSING','IN_REPAIR','RESOLVED')
                 ORDER BY opened_at,id FOR UPDATE
                """, (rs, row) -> new IncidentCandidate(rs.getObject("id", UUID.class), rs.getString("incident_no"),
                rs.getString("status"), rs.getInt("version")), equipmentId);
    }

    private List<RequestAlarm> newActiveAlarmDetails(UUID equipmentId, UUID incidentId) {
        return jdbc.query("""
                SELECT f.occurrence_id,fc.code,fc.title,fc.severity,f.raised_at
                  FROM fault_events f JOIN fault_codes fc ON fc.id=f.fault_code_id
                 WHERE f.equipment_id=? AND f.status='ACTIVE'
                   AND NOT EXISTS (
                       SELECT 1 FROM incident_fault_events x
                        WHERE x.incident_id=? AND x.fault_event_id=f.id
                   )
                   AND NOT EXISTS (SELECT 1 FROM maintenance_incidents owner
                                     WHERE owner.id=f.incident_id AND owner.status<>'CLOSED')
                 ORDER BY f.raised_at,f.occurrence_id
                """, (rs, row) -> new RequestAlarm(rs.getObject("occurrence_id", UUID.class), rs.getString("code"),
                rs.getString("title"), rs.getString("severity"), rs.getTimestamp("raised_at").toInstant()), equipmentId, incidentId);
    }

    private AlarmAssociationRequiredException associationRequired(UUID incidentId) {
        ApiDtos.IncidentResponse incident = maintenance.getIncident(incidentId);
        UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, incident.equipmentCode());
        RequestCandidate candidate = new RequestCandidate(incident.id(), incident.incidentNo(), incident.status(),
                incident.version(), incident.equipmentCode());
        List<RequestAlarm> alarms = equipmentId == null ? List.of() : newActiveAlarmDetails(equipmentId, incidentId);
        return new AlarmAssociationRequiredException(List.of(candidate), alarms);
    }

    public ApiDtos.IncidentWorkflow accept(UUID incidentId, AcceptRequest request, Authentication authentication) {
        requireRole(authentication, "ENGINEER", "ADMIN");
        validateMutationId(request == null ? null : request.clientRequestId());
        UUID actor = userId(authentication);
        UUID stableActivityId = derivedRequestId(actor, request.clientRequestId(), "accept");
        transactions.executeWithoutResult(tx -> {
            LockedIncident current = lockIncident(incidentId);
            Integer replay = jdbc.queryForObject("SELECT count(*) FROM maintenance_activity WHERE incident_id=? AND client_event_id=? AND kind='STATE_CHANGE'",
                    Integer.class, incidentId, stableActivityId);
            if (replay != null && replay > 0) {
                verifyRequestPayload(incidentId, stableActivityId, "ACCEPT", request.clientRequestId().toString());
                return;
            }
            if (request.version() == null || request.version() != current.version()) throw ApiException.conflict("事件已更新，請先重新載入最新處理進度。");
            if ("CLOSED".equals(current.status())) throw ApiException.conflict("此事件已結案；若設備再次異常，請建立新報修。");
            if ("RESOLVED".equals(current.status())) throw ApiException.conflict("此事件已完成維修紀錄，請使用「繼續維修」保留舊紀錄並開始新一輪。");
            if ("OPEN".equals(current.status()) || "DIAGNOSING".equals(current.status())) {
                ApiDtos.IncidentWorkflow snapshot = workflow(incidentId, authentication);
                if (!snapshot.newActiveAlarms().isEmpty()) throw associationRequired(incidentId);
            }
            if ("IN_REPAIR".equals(current.status())) {
                if (current.assignedUserId() == null) {
                    Instant now = Instant.now();
                    jdbc.update("UPDATE maintenance_incidents SET assigned_user_id=?,version=version+1 WHERE id=? AND version=?",
                            actor, incidentId, current.version());
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("from", "IN_REPAIR"); payload.put("to", "IN_REPAIR"); payload.put("requestKind", "ACCEPT");
                    payload.put("clientRequestId", request.clientRequestId().toString());
                    insertStateActivity(incidentId, actor, "IN_REPAIR", "IN_REPAIR", now, stableActivityId, payload);
                }
                return;
            }
            Instant now = Instant.now();
            String from = current.status();
            jdbc.update("""
                    UPDATE maintenance_incidents SET status='IN_REPAIR',assigned_user_id=COALESCE(assigned_user_id,?),
                           started_at=COALESCE(started_at,?),version=version+1 WHERE id=? AND version=?
                    """, actor, Timestamp.from(now), incidentId, current.version());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("from", from);
            payload.put("to", "IN_REPAIR");
            payload.put("requestKind", "ACCEPT");
            payload.put("clientRequestId", request.clientRequestId().toString());
            payload.put("transitions", "OPEN".equals(from) ? List.of("OPEN", "DIAGNOSING", "IN_REPAIR") : List.of("DIAGNOSING", "IN_REPAIR"));
            insertStateActivity(incidentId, actor, from, "IN_REPAIR", now, stableActivityId, payload);
        });
        return workflow(incidentId, authentication);
    }

    public ApiDtos.IncidentWorkflow acceptFromEquipment(AcceptFromEquipment request, Authentication authentication) {
        requireRole(authentication, "ENGINEER", "ADMIN");
        if (request == null || request.clientRequestId() == null) throw ApiException.invalid("clientRequestId 必填。");
        String equipmentCode = clean(request.equipmentCode());
        if (equipmentCode == null || equipmentCode.length() > 64) throw ApiException.invalid("請選擇有效設備。");
        // 先解析既有案件，避免單純進入工作台又新增一次報修活動。
        UUID actor = userId(authentication);
        return transactions.execute(tx -> {
            // 與報修使用相同鎖順序，避免相同請求同時接手與報修互相等待。
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs -> null,actor + ":" + request.clientRequestId());
            UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=? FOR UPDATE",
                    rs -> rs.next() ? rs.getObject(1, UUID.class) : null, equipmentCode);
            if (equipmentId == null) throw ApiException.notFound("找不到指定設備。");
            List<IncidentCandidate> candidates = activeIncidents(equipmentId);
            UUID incidentId;
            if (request.incidentId() != null) {
                incidentId = candidates.stream().filter(value -> value.id().equals(request.incidentId()))
                        .map(IncidentCandidate::id).findFirst()
                        .orElseThrow(() -> ApiException.conflict("所選維修事件已變更，請查看最新進度。"));
            } else if (candidates.size() == 1) {
                incidentId = candidates.getFirst().id();
            } else if (candidates.size() > 1) {
                throw new AmbiguousIncidentException(candidates.stream().map(value -> new RequestCandidate(value.id(),
                        value.incidentNo(), value.status(), value.version(), equipmentCode)).toList());
            } else {
                RequestResponse created = request(new RequestCreate(equipmentCode, null, request.clientRequestId(), null), authentication);
                incidentId = created.incident().id();
            }
            ApiDtos.IncidentWorkflow current = workflow(incidentId, authentication);
            if (!current.newActiveAlarms().isEmpty() || "IN_REPAIR".equals(current.incident().status())
                    || "RESOLVED".equals(current.incident().status())) return current;
            if ("CLOSED".equals(current.incident().status())) throw ApiException.conflict("此事件已結案，請查看最新設備狀態。");
            return accept(incidentId, new AcceptRequest(current.incident().version(), request.clientRequestId()), authentication);
        });
    }

    /** 精確核對新發警報，在同一交易內完成接手或續修，不送出設備控制。 */
    public ApiDtos.IncidentWorkflow reviewNewAlarms(UUID incidentId, ReviewRequest request, Authentication authentication) {
        requireRole(authentication, "ENGINEER", "ADMIN");
        validateMutationId(request == null ? null : request.clientRequestId());
        if (request.version() == null || request.occurrenceIds() == null || request.occurrenceIds().isEmpty()
                || request.occurrenceIds().stream().anyMatch(java.util.Objects::isNull)
                || request.occurrenceIds().stream().distinct().count() != request.occurrenceIds().size()) {
            throw ApiException.invalid("請核對完整的新警報清單。");
        }
        UUID actor = userId(authentication);
        UUID stableId = derivedRequestId(actor, request.clientRequestId(), "review-new-alarms");
        List<String> requested = request.occurrenceIds().stream().map(UUID::toString).sorted().toList();
        transactions.executeWithoutResult(tx -> {
            IncidentIdentity current = lockIncidentIdentity(incidentId);
            String previous = jdbc.query("SELECT payload::text FROM maintenance_activity WHERE incident_id=? AND client_event_id=? AND kind='STATE_CHANGE'",
                    rs -> rs.next() ? rs.getString(1) : null, incidentId, stableId);
            if (previous != null) {
                Map<String, Object> saved = jsonMap(previous);
                if (!"REVIEW_NEW_ALARMS".equals(saved.get("requestKind")) || !requested.equals(saved.get("occurrenceIds"))
                        || !request.version().toString().equals(text(saved.get("incidentVersion")))) {
                    throw ApiException.conflict("相同請求已用於不同警報範圍，請重新核對。");
                }
                return;
            }
            if (request.version() != current.version() || "CLOSED".equals(current.status())) {
                throw ApiException.conflict("維修事件已變更，請重新核對最新狀態。");
            }
            if (controlService.refreshPendingForWorkflow(incidentId, current.equipmentCode())) {
                throw ApiException.conflict("設備控制仍待回覆，請等待最新狀態。");
            }
            // 沿用工業快照的交易鎖，確認範圍不能因時間差而擴大。
            jdbc.queryForObject("SELECT current_run_id FROM industrial_run_state WHERE singleton_id=1 FOR UPDATE",
                    (rs, row) -> rs.getObject("current_run_id", UUID.class));
            UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=?",
                    rs -> rs.next() ? rs.getObject(1, UUID.class) : null, current.equipmentCode());
            if (equipmentId == null) throw ApiException.notFound("找不到設備。");
            List<AlarmReference> active = activeAlarms(equipmentId);
            Set<UUID> unreviewed = newActiveAlarmDetails(equipmentId, incidentId).stream()
                    .map(RequestAlarm::occurrenceId).collect(java.util.stream.Collectors.toSet());
            List<AlarmReference> newlyRaised = active.stream().filter(value -> unreviewed.contains(value.occurrenceId())).toList();
            List<String> actual = newlyRaised.stream().map(value -> value.occurrenceId().toString()).sorted().toList();
            if (!requested.equals(actual)) throw associationRequired(incidentId);
            linkCurrentAlarms(incidentId, equipmentId, newlyRaised);
            Instant now = Instant.now();
            jdbc.update("""
                    UPDATE maintenance_incidents SET status='IN_REPAIR',assigned_user_id=COALESCE(assigned_user_id,?),
                           started_at=COALESCE(started_at,?),version=version+1 WHERE id=? AND version=?
                    """, actor, Timestamp.from(now), incidentId, current.version());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("from", current.status()); payload.put("to", "IN_REPAIR");
            payload.put("requestKind", "REVIEW_NEW_ALARMS");
            payload.put("clientRequestId", request.clientRequestId().toString());
            payload.put("incidentVersion", request.version()); payload.put("occurrenceIds", requested);
            if ("OPEN".equals(current.status())) payload.put("transitions", List.of("OPEN", "DIAGNOSING", "IN_REPAIR"));
            insertStateActivity(incidentId, actor, current.status(), "IN_REPAIR", now, stableId, payload);
        });
        return workflow(incidentId, authentication);
    }

    /** 將精確選定的未歸屬警報轉派至另一案件；不更動原 MR 或設備控制狀態。 */
    public ApiDtos.IncidentWorkflow splitNewAlarms(UUID sourceId, SplitRequest request, Authentication authentication) {
        requireRole(authentication, "ENGINEER", "ADMIN");
        validateMutationId(request == null ? null : request.clientRequestId());
        if (request.version() == null || request.occurrenceIds() == null || request.occurrenceIds().isEmpty()
                || request.expectedNewOccurrenceIds() == null || request.targetIncidentId() != null && request.targetVersion() == null
                || request.occurrenceIds().stream().anyMatch(java.util.Objects::isNull)
                || request.expectedNewOccurrenceIds().stream().anyMatch(java.util.Objects::isNull)
                || request.occurrenceIds().stream().distinct().count() != request.occurrenceIds().size())
            throw ApiException.invalid("請選擇要分流的獨立警報並核對範圍。");
        UUID actor = userId(authentication);
        UUID eventId = derivedRequestId(actor, request.clientRequestId(), "split-new-alarms");
        List<String> selected = request.occurrenceIds().stream().map(UUID::toString).sorted().toList();
        List<String> baseline = request.expectedNewOccurrenceIds().stream().map(UUID::toString).sorted().toList();
        UUID targetId = transactions.execute(tx -> {
            String equipmentCode = maintenance.getIncident(sourceId).equipmentCode();
            UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=? FOR UPDATE",
                    rs -> rs.next() ? rs.getObject(1, UUID.class) : null, equipmentCode);
            if (equipmentId == null) throw ApiException.notFound("找不到設備。");
            List<IncidentCandidate> candidates = activeIncidents(equipmentId);
            String replay = jdbc.query("SELECT payload::text FROM maintenance_activity WHERE incident_id=? AND client_event_id=? AND kind='ALARM_LINK'",
                    rs -> rs.next() ? rs.getString(1) : null, sourceId, eventId);
            if (replay != null) {
                Map<String,Object> saved = jsonMap(replay);
                if (!selected.equals(saved.get("occurrenceIds")) || !baseline.equals(saved.get("baselineOccurrenceIds"))
                        || !request.version().toString().equals(text(saved.get("sourceVersion")))
                        || !java.util.Objects.equals(request.targetIncidentId() == null ? "" : request.targetIncidentId().toString(), saved.get("requestedTarget"))
                        || (saved.containsKey("targetVersion") && !java.util.Objects.equals(request.targetVersion() == null ? "" : request.targetVersion().toString(),text(saved.get("targetVersion")))))
                    throw ApiException.conflict("相同請求已用於其他分流範圍。");
                return UUID.fromString(text(saved.get("targetIncidentId")));
            }
            IncidentCandidate source = candidates.stream().filter(item -> item.id().equals(sourceId)).findFirst()
                    .orElseThrow(() -> ApiException.conflict("原案件已結案，不能變更。"));
            if (request.version() != source.version() || sourceId.equals(request.targetIncidentId()))
                throw ApiException.conflict("案件已更新或目的案件不正確，請重新核對。");
            if (controlService.refreshPendingForWorkflow(sourceId, equipmentCode))
                throw ApiException.conflict("設備控制尚待回覆，請先等待。");
            jdbc.queryForObject("SELECT current_run_id FROM industrial_run_state WHERE singleton_id=1 FOR UPDATE",
                    (rs,row) -> rs.getObject("current_run_id",UUID.class));
            List<AlarmReference> active = activeAlarms(equipmentId);
            List<String> actual = newActiveAlarmDetails(equipmentId,sourceId).stream()
                    .map(value -> value.occurrenceId().toString()).sorted().toList();
            if (!actual.equals(baseline) || !actual.containsAll(selected)) throw associationRequired(sourceId);
            List<AlarmReference> alarms = active.stream().filter(item -> request.occurrenceIds().contains(item.occurrenceId())).toList();
            UUID target;
            if (request.targetIncidentId() == null) target = createUnassignedIncident(equipmentId,equipmentCode,alarms,actor);
            else {
                IncidentCandidate destination = candidates.stream().filter(item -> item.id().equals(request.targetIncidentId())).findFirst()
                        .orElseThrow(() -> ApiException.conflict("目的案件已結案或不屬於此設備。"));
                if (request.targetVersion() != destination.version()) throw ApiException.conflict("目的案件已更新。");
                linkCurrentAlarms(destination.id(),equipmentId,alarms);
                if ("RESOLVED".equals(destination.status())) {
                    jdbc.update("UPDATE maintenance_incidents SET status='IN_REPAIR',version=version+1 WHERE id=? AND version=?",destination.id(),destination.version());
                    insertStateActivity(destination.id(),actor,"RESOLVED","IN_REPAIR",Instant.now(),null,
                            Map.of("from","RESOLVED","to","IN_REPAIR","requestKind","SPLIT_NEW_ALARMS","occurrenceIds",selected));
                } else jdbc.update("UPDATE maintenance_incidents SET version=version+1 WHERE id=? AND version=?",destination.id(),destination.version());
                target = destination.id();
            }
            jdbc.update("UPDATE maintenance_incidents SET version=version+1 WHERE id=? AND version=?",sourceId,source.version());
            Map<String,Object> payload = new LinkedHashMap<>();
            payload.put("occurrenceIds",selected); payload.put("baselineOccurrenceIds",baseline);
            payload.put("sourceVersion",request.version()); payload.put("requestedTarget",request.targetIncidentId()==null?"":request.targetIncidentId().toString());
            payload.put("targetVersion",request.targetVersion()==null?"":request.targetVersion().toString());
            payload.put("targetIncidentId",target.toString()); payload.put("text","獨立異常已分流至另一維修案件。");
            jdbc.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,client_event_id,occurred_at,payload)
                    VALUES (?,?,?,'ALARM_LINK',?,?,?::jsonb)
                    """,UUID.randomUUID(),sourceId,actor,eventId,Timestamp.from(Instant.now()),json(payload));
            jdbc.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,occurred_at,payload)
                    VALUES (?,?,?,'ALARM_LINK',?,?::jsonb)
                    """,UUID.randomUUID(),target,actor,Timestamp.from(Instant.now()),
                    json(Map.of("occurrenceIds",selected,"sourceIncidentId",sourceId.toString(),"text","已接收獨立異常。")));
            return target;
        });
        return workflow(targetId,authentication);
    }

    public ApiDtos.IncidentWorkflow resume(UUID incidentId, ResumeRequest request, Authentication authentication) {
        requireRole(authentication, "ENGINEER", "ADMIN");
        validateMutationId(request == null ? null : request.clientRequestId());
        UUID actor = userId(authentication);
        UUID stableActivityId = derivedRequestId(actor, request.clientRequestId(), "resume");
        transactions.executeWithoutResult(tx -> {
            LockedIncident current = lockIncident(incidentId);
            Integer replay = jdbc.queryForObject("SELECT count(*) FROM maintenance_activity WHERE incident_id=? AND client_event_id=? AND kind='STATE_CHANGE'",
                    Integer.class, incidentId, stableActivityId);
            if (replay != null && replay > 0) {
                verifyRequestPayload(incidentId, stableActivityId, "RESUME", request.clientRequestId().toString());
                return;
            }
            if (request.version() == null || request.version() != current.version()) throw ApiException.conflict("事件已更新，請重新載入最新處理進度。");
            if (!"RESOLVED".equals(current.status())) throw ApiException.conflict("只有等待交付的事件可繼續維修；請重新確認目前狀態。");
            ApiDtos.IncidentWorkflow currentWorkflow = workflow(incidentId, authentication);
            if (!currentWorkflow.newActiveAlarms().isEmpty()) throw associationRequired(incidentId);
            Instant now = Instant.now();
            jdbc.update("UPDATE maintenance_incidents SET status='IN_REPAIR',version=version+1 WHERE id=? AND version=?",
                    incidentId, current.version());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("from", "RESOLVED"); payload.put("to", "IN_REPAIR"); payload.put("requestKind", "RESUME");
            payload.put("clientRequestId", request.clientRequestId().toString());
            insertStateActivity(incidentId, actor, "RESOLVED", "IN_REPAIR", now, stableActivityId, payload);
        });
        return workflow(incidentId, authentication);
    }

    public ApiDtos.IncidentWorkflow completeDelivery(UUID incidentId, DeliveryRequest request, Authentication authentication) {
        requireRole(authentication, "ENGINEER", "ADMIN");
        validateMutationId(request == null ? null : request.clientRequestId());
        if (request.recordId() == null || request.deliveryConfirmation() == null || !Boolean.TRUE.equals(request.deliveryConfirmation().confirmed())) {
            throw ApiException.invalid("請在確認報告及最新設備狀態後，再確認交付並結案。");
        }
        UUID actor = userId(authentication);
        UUID stableEventId = derivedRequestId(actor, request.clientRequestId(), "delivery");
        transactions.executeWithoutResult(tx -> {
            IncidentIdentity incident = lockIncidentIdentity(incidentId);
            DeliveryReceipt replay = deliveryReceipt(incidentId, stableEventId);
            if (replay != null) {
                if (!request.recordId().equals(replay.recordId())) throw ApiException.conflict("相同 clientRequestId 已用於不同維修紀錄。");
                return;
            }
            if (request.version() == null || request.version() != incident.version()) throw ApiException.conflict("事件已更新，請重新載入最新處理進度。");
            if ("CLOSED".equals(incident.status())) throw ApiException.conflict("事件已結案；請查看正式維修紀錄。");
            if (!"RESOLVED".equals(incident.status())) throw ApiException.conflict("請先儲存本次維修成果，再確認交付。");
            UUID latestRecord = maintenance.latestRecordId(incidentId);
            if (!request.recordId().equals(latestRecord)) throw ApiException.conflict("指定紀錄不是此事件最新維修成果，請重新載入後核對。");
            ApiDtos.MaintenanceRecordResponse record = maintenance.getRecord(request.recordId());
            if (!"RESOLVED".equals(record.result())) throw ApiException.conflict("最新維修成果尚未標記為已排除，不能結案。");
            if (maintenance.hasDeferredResolution(record) || maintenance.hasUnreviewedReportSources(incidentId))
                throw ApiException.conflict("案件有未核對的新工作，請繼續維修並保存新的成果後再交付。");

            UUID equipmentId = jdbc.query("SELECT equipment_id FROM maintenance_incidents WHERE id=?",
                    rs -> rs.next() ? rs.getObject(1, UUID.class) : null, incidentId);
            // 交付與不同案件的同設備控制預留採用同一把交易鎖。
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs -> null,"equipment-control:"+equipmentId);
            if (controlService.refreshPendingForWorkflow(incidentId, incident.equipmentCode())) {
                throw ApiException.conflict("設備控制命令尚待新快照確認；請先查看最新設備狀態，再確認交付。");
            }
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM maintenance_drafts WHERE record_id=? AND state<>'CONFIRMED')
                    """, Boolean.class, latestRecord)))
                throw ApiException.conflict("正式紀錄尚有提交步驟待完成，請先完成原提交。");

            // Industrial snapshots and final delivery are serialized on this existing global run row.
            jdbc.queryForObject("SELECT current_run_id FROM industrial_run_state WHERE singleton_id=1 FOR UPDATE",
                    (rs, row) -> rs.getObject("current_run_id", UUID.class));
            EquipmentEvidence evidence = equipmentEvidence(incident.equipmentCode(), true);
            if (evidence == null || !evidence.available()) throw ApiException.unavailable("目前沒有設備監控資料；維修成果已保留，資料恢復後再確認交付。");
            if (!evidence.fresh()) throw ApiException.conflict("設備監控資料已逾時；已顯示最後已知狀態，請取得新快照後再確認交付。");
            if (!evidence.activeAlarms().isEmpty()) throw ApiException.conflict("設備仍有作用中警報；請核對警報範圍並處理後再確認交付。");
            if (!"RUNNING".equals(evidence.operatingState())) throw ApiException.conflict("警報已解除，設備仍未運轉；可先保存成果，確認恢復後再交付。");

            Instant now = Instant.now();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("recordId", request.recordId().toString());
            payload.put("incidentVersion", incident.version());
            payload.put("equipmentCode", incident.equipmentCode());
            payload.put("snapshotRunId", evidence.runId() == null ? "" : evidence.runId().toString());
            payload.put("snapshotSequence", evidence.sequence());
            payload.put("snapshotObservedAt", evidence.observedAt() == null ? "" : evidence.observedAt().toString());
            payload.put("operatingState", evidence.operatingState());
            payload.put("activeOccurrenceIds", List.of());
            payload.put("humanConfirmed", true);
            jdbc.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,client_event_id,occurred_at,payload)
                    VALUES (?,?,?,'DELIVERY_VERIFIED',?,?,?::jsonb)
                    """, UUID.randomUUID(), incidentId, actor, stableEventId, Timestamp.from(now), json(payload));
            jdbc.update("UPDATE maintenance_incidents SET status='CLOSED',closed_at=?,version=version+1 WHERE id=? AND version=?",
                    Timestamp.from(now), incidentId, incident.version());
            insertStateActivity(incidentId, actor, "RESOLVED", "CLOSED", now, null);
        });
        return workflow(incidentId, authentication);
    }

    public ApiDtos.IncidentWorkflow workflow(UUID incidentId, Authentication authentication) {
        ApiDtos.IncidentResponse full = maintenance.getIncident(incidentId);
        EquipmentEvidence evidence = equipmentEvidence(full.equipmentCode(), false);
        boolean controlPending = controlService.refreshPendingForWorkflow(incidentId, full.equipmentCode());
        List<ApiDtos.AlarmResponse> linked = maintenance.incidentAlarms(incidentId);
        List<ApiDtos.AlarmResponse> active = evidence == null ? monitoring.equipment(full.equipmentCode()).activeAlarms() : evidence.activeAlarms();
        Set<UUID> linkedIds = linked.stream().map(ApiDtos.AlarmResponse::occurrenceId).collect(java.util.stream.Collectors.toSet());
        List<ApiDtos.AlarmSummary> linkedSummary = linked.stream().map(value -> new ApiDtos.AlarmSummary(value.occurrenceId(), value.code(), value.title(),
                value.status(), value.raisedAt(), value.clearedAt(), value.severity(), value.incidentId())).toList();
        List<ApiDtos.AlarmSummary> activeSummary = active.stream().map(value -> new ApiDtos.AlarmSummary(value.occurrenceId(), value.code(), value.title(),
                value.status(), value.raisedAt(), value.clearedAt(), value.severity(), value.incidentId())).toList();
        UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=?", rs -> rs.next() ? rs.getObject(1,UUID.class) : null, full.equipmentCode());
        Set<UUID> unreviewedIds = equipmentId == null ? Set.of() : newActiveAlarmDetails(equipmentId,incidentId).stream()
                .map(RequestAlarm::occurrenceId).collect(java.util.stream.Collectors.toSet());
        List<ApiDtos.AlarmSummary> newActive = activeSummary.stream().filter(value -> unreviewedIds.contains(value.occurrenceId())).toList();
        boolean hasLinkedActive = active.stream().anyMatch(value -> linkedIds.contains(value.occurrenceId()));
        ApiDtos.MaintenanceRecordResponse latest = latestRecord(incidentId);
        boolean monitoringValid = evidence != null && evidence.available() && evidence.fresh();
        boolean noAlarms = active.isEmpty();
        boolean running = evidence != null && "RUNNING".equals(evidence.operatingState());
        boolean needsReportReview = "RESOLVED".equals(full.status()) && latest != null
                && (maintenance.hasDeferredResolution(latest) || maintenance.hasUnreviewedReportSources(incidentId));
        boolean canConfirm = !needsReportReview && !controlPending && monitoringValid && noAlarms && running && latest != null && "RESOLVED".equals(latest.result())
                && "RESOLVED".equals(full.status());
        boolean humanConfirmed = "CLOSED".equals(full.status()) && latest != null && hasDeliveryReceipt(incidentId, latest.id());
        List<ApiDtos.WorkflowBlocker> blockers = blockers(full, evidence, active, newActive, latest, canConfirm, controlPending);
        if (needsReportReview) blockers.add(new ApiDtos.WorkflowBlocker("REPORT_REVIEW_REQUIRED",
                "有尚未核對的工作紀錄，請繼續維修並建立新成果後再交付。", "RESUME_REPAIR", null, null, full.version()));
        String displayStatus = switch (full.status()) {
            case "OPEN" -> "PENDING";
            case "DIAGNOSING", "IN_REPAIR" -> "PROCESSING";
            case "RESOLVED" -> "AWAITING_DELIVERY";
            default -> "CLOSED";
        };
        boolean engineer = hasRole(authentication, "ENGINEER") || hasRole(authentication, "ADMIN");
        List<String> allowed = new ArrayList<>();
        if ("CLOSED".equals(full.status())) allowed.add("VIEW_HISTORY");
        else if (!engineer) allowed.add("REPORT_OBSERVATION");
        else {
            if (!newActive.isEmpty() && !controlPending) allowed.add("REVIEW_NEW_ALARMS");
            if (("OPEN".equals(full.status()) || "DIAGNOSING".equals(full.status())) && newActive.isEmpty()) allowed.add("ACCEPT_INCIDENT");
            else if ("IN_REPAIR".equals(full.status())) {
                allowed.add("ADD_NOTE"); allowed.add("PREPARE_REPORT"); allowed.add("COMPLETE_REPAIR");
                if (!controlPending && newActive.isEmpty() && hasLinkedActive && monitoringValid) allowed.add("PREVIEW_ALARM_CLEAR");
                if (!controlPending && newActive.isEmpty() && noAlarms && monitoringValid && !running) allowed.add("RESTORE_OPERATION");
            } else if ("RESOLVED".equals(full.status())) {
                allowed.add("ADD_NOTE");
                if (!controlPending && newActive.isEmpty() && hasLinkedActive && monitoringValid) allowed.add("PREVIEW_ALARM_CLEAR");
                if (!controlPending && newActive.isEmpty() && noAlarms && monitoringValid && !running) allowed.add("RESTORE_OPERATION");
                if (canConfirm) allowed.add("COMPLETE_DELIVERY");
                if (!controlPending && newActive.isEmpty()) allowed.add("RESUME_REPAIR");
            }
        }
        String nextAction = nextAction(full.status(), evidence, active, newActive, latest, canConfirm, controlPending, engineer);
        if (needsReportReview && engineer && !controlPending && newActive.isEmpty()) nextAction = "RESUME_REPAIR";
        if ("PREVIEW_ALARM_CLEAR".equals(nextAction) && !hasLinkedActive) nextAction = "WAIT_FOR_MONITORING";
        ApiDtos.IncidentWorkflowIncident incident = new ApiDtos.IncidentWorkflowIncident(full.id(), full.incidentNo(), full.status(), full.version(),
                full.equipmentCode(), full.openedAt(), full.startedAt(), full.resolvedAt(), full.closedAt(), full.assignedUserName());
        ApiDtos.WorkflowEquipment equipment = new ApiDtos.WorkflowEquipment(full.equipmentCode(), full.equipmentName(),
                evidence == null ? null : evidence.observedAt(), Instant.now(), evidence == null || !evidence.available() ? "UNAVAILABLE" : evidence.fresh() ? "FRESH" : "STALE",
                evidence == null || !evidence.available() ? "UNKNOWN" : evidence.operatingState(), evidence == null ? null : evidence.snapshotIdentity());
        ApiDtos.DeliveryStatus delivery = new ApiDtos.DeliveryStatus(monitoringValid, noAlarms, running, humanConfirmed,
                canConfirm && !humanConfirmed);
        return new ApiDtos.IncidentWorkflow(incident, displayStatus, equipment, linkedSummary, newActive, activeSummary,
                latest, delivery, allowed, blockers, nextAction, full.updatedAt());
    }

    private List<ApiDtos.WorkflowBlocker> blockers(ApiDtos.IncidentResponse incident, EquipmentEvidence evidence,
            List<ApiDtos.AlarmResponse> active, List<ApiDtos.AlarmSummary> newAlarms,
            ApiDtos.MaintenanceRecordResponse latest, boolean canConfirm, boolean controlPending) {
        List<ApiDtos.WorkflowBlocker> blockers = new ArrayList<>();
        if ("CLOSED".equals(incident.status())) return blockers;
        if (evidence == null || !evidence.available()) blockers.add(new ApiDtos.WorkflowBlocker("MONITORING_UNAVAILABLE", "目前沒有有效設備快照；可先保存維修成果，監控恢復後再交付。", "WAIT_FOR_MONITORING", null, null, null));
        else if (!evidence.fresh()) blockers.add(new ApiDtos.WorkflowBlocker("STALE_TELEMETRY", "設備資料已逾時；以下僅顯示最後已知狀態。", "WAIT_FOR_MONITORING", null, evidence.observedAt(), null));
        if (controlPending) blockers.add(new ApiDtos.WorkflowBlocker("CONTROL_PENDING", "設備控制命令尚待新快照確認；請先查看最新狀態，避免重複送出命令。", "WAIT_FOR_CONTROL_RESULT", null, evidence == null ? null : evidence.observedAt(), incident.version()));
        if (!newAlarms.isEmpty()) blockers.add(new ApiDtos.WorkflowBlocker("NEW_ACTIVE_ALARMS", "設備出現尚未關聯此事件的新警報，請先核對新異常。", "REVIEW_NEW_ALARMS", newAlarms.size(), null, incident.version()));
        if (!active.isEmpty()) blockers.add(new ApiDtos.WorkflowBlocker("ACTIVE_ALARMS", "設備仍有作用中警報；請確認實際處理完成的警報範圍。", "PREVIEW_ALARM_CLEAR", active.size(), null, incident.version()));
        if (evidence != null && evidence.available() && !"RUNNING".equals(evidence.operatingState())) blockers.add(new ApiDtos.WorkflowBlocker("EQUIPMENT_STOPPED", "設備目前未回報運轉；警報解除不代表設備已恢復。", "RESTORE_OPERATION", null, evidence.observedAt(), null));
        if (latest == null) blockers.add(new ApiDtos.WorkflowBlocker("REPORT_REQUIRED", "尚未保存本次維修成果；設備交付確認仍可稍後完成。", "PREPARE_REPORT", null, null, null));
        else if (!"RESOLVED".equals(latest.result())) blockers.add(new ApiDtos.WorkflowBlocker("REPORT_NOT_RESOLVED", "最新維修成果尚未確認故障已排除；可先保存紀錄並繼續維修。", "RESUME_REPAIR", null, latest.confirmedAt(), null));
        if ("RESOLVED".equals(incident.status()) && !canConfirm && latest != null && "RESOLVED".equals(latest.result())) {
            blockers.add(new ApiDtos.WorkflowBlocker("DELIVERY_NOT_CONFIRMED", "維修成果已保存；設備符合交付條件後即可直接確認交付。", "WAIT_FOR_MONITORING", null, null, incident.version()));
        }
        return blockers;
    }

    private String nextAction(String status, EquipmentEvidence evidence, List<ApiDtos.AlarmResponse> active,
            List<ApiDtos.AlarmSummary> newActive, ApiDtos.MaintenanceRecordResponse latest,
            boolean canConfirm, boolean controlPending, boolean engineer) {
        if ("CLOSED".equals(status)) return "VIEW_HISTORY";
        if (!engineer) return "REPORT_OBSERVATION";
        if (!newActive.isEmpty()) return "REVIEW_NEW_ALARMS";
        if ("OPEN".equals(status) || "DIAGNOSING".equals(status)) return "ACCEPT_INCIDENT";
        if ("IN_REPAIR".equals(status)) return "COMPLETE_REPAIR";
        if (controlPending) return "WAIT_FOR_CONTROL_RESULT";
        if (latest == null || !"RESOLVED".equals(latest.result())) return "RESUME_REPAIR";
        if (evidence == null || !evidence.available() || !evidence.fresh()) return "WAIT_FOR_MONITORING";
        if (!active.isEmpty()) return "PREVIEW_ALARM_CLEAR";
        if (!"RUNNING".equals(evidence.operatingState())) return "RESTORE_OPERATION";
        return canConfirm ? "COMPLETE_DELIVERY" : "WAIT_FOR_MONITORING";
    }

    private EquipmentEvidence equipmentEvidence(String equipmentCode, boolean lock) {
        UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, equipmentCode);
        if (equipmentId == null) return null;
        List<EquipmentStatusRow> rows = jdbc.query("SELECT operating_state,observed_at,received_at,run_id,sequence,COALESCE(run_id=(SELECT current_run_id FROM industrial_run_state WHERE singleton_id=1),false) AS current_run FROM equipment_status WHERE equipment_id=?"
                + (lock ? " FOR UPDATE" : ""), (rs, row) -> {
            Timestamp received = rs.getTimestamp("received_at");
            Timestamp observed = rs.getTimestamp("observed_at");
            if (received == null) return null;
            boolean fresh = rs.getBoolean("current_run") && !MonitoringService.staleSnapshot(observed == null ? null : observed.toInstant(), received.toInstant());
            UUID runId = rs.getObject("run_id", UUID.class);
            long sequence = rs.getLong("sequence");
            String identity = (runId == null ? "" : runId.toString()) + ":" + sequence;
            return new EquipmentStatusRow(rs.getString("operating_state"), observed == null ? null : observed.toInstant(), fresh,
                    runId, sequence, identity);
        }, equipmentId);
        if (rows.isEmpty() || rows.getFirst() == null) {
            return new EquipmentEvidence("OFFLINE", null, false, false, null, 0, null,
                    monitoring.equipment(equipmentCode).activeAlarms());
        }
        EquipmentStatusRow status = rows.getFirst();
        return new EquipmentEvidence(status.operatingState(), status.observedAt(), true, status.fresh(), status.runId(),
                status.sequence(), status.snapshotIdentity(), monitoring.equipment(equipmentCode).activeAlarms());
    }

    private ApiDtos.MaintenanceRecordResponse latestRecord(UUID incidentId) {
        UUID id = maintenance.latestRecordId(incidentId);
        return id == null ? null : maintenance.getRecord(id);
    }

    private boolean hasDeliveryReceipt(UUID incidentId, UUID recordId) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM maintenance_activity
                 WHERE incident_id=? AND kind='DELIVERY_VERIFIED' AND payload->>'recordId'=?
                 """, Integer.class, incidentId, recordId.toString());
        return count != null && count > 0;
    }

    private DeliveryReceipt deliveryReceipt(UUID incidentId, UUID clientRequestId) {
        return jdbc.query("""
                SELECT payload->>'recordId' AS record_id FROM maintenance_activity
                 WHERE incident_id=? AND kind='DELIVERY_VERIFIED' AND client_event_id=? LIMIT 1
                """, rs -> rs.next() ? new DeliveryReceipt(UUID.fromString(rs.getString("record_id"))) : null, incidentId, clientRequestId);
    }

    private LockedIncident lockIncident(UUID id) {
        LockedIncident value = jdbc.query("SELECT status,version,assigned_user_id FROM maintenance_incidents WHERE id=? FOR UPDATE",
                rs -> rs.next() ? new LockedIncident(rs.getString("status"), rs.getInt("version"), rs.getObject("assigned_user_id", UUID.class)) : null, id);
        if (value == null) throw ApiException.notFound("找不到指定維修事件。");
        return value;
    }

    private IncidentIdentity lockIncidentIdentity(UUID id) {
        IncidentIdentity value = jdbc.query("""
                SELECT i.status,i.version,e.code AS equipment_code FROM maintenance_incidents i
                JOIN equipment e ON e.id=i.equipment_id WHERE i.id=? FOR UPDATE OF i
                """, rs -> rs.next() ? new IncidentIdentity(rs.getString("status"), rs.getInt("version"), rs.getString("equipment_code")) : null, id);
        if (value == null) throw ApiException.notFound("找不到指定維修事件。");
        return value;
    }

    private void verifyRequestPayload(UUID incidentId, UUID eventId, String kind, String requestId) {
        String stored = jdbc.query("SELECT payload->>'clientRequestId' FROM maintenance_activity WHERE incident_id=? AND client_event_id=?",
                rs -> rs.next() ? rs.getString(1) : null, incidentId, eventId);
        if (!requestId.equals(stored)) throw ApiException.conflict("相同 clientRequestId 已用於其他操作。");
    }

    private void insertStateActivity(UUID incidentId, UUID actor, String from, String to, Instant at, UUID clientEventId) {
        Map<String, Object> payload = new LinkedHashMap<>(); payload.put("from", from); payload.put("to", to);
        insertStateActivity(incidentId, actor, from, to, at, clientEventId, payload);
    }

    private void insertStateActivity(UUID incidentId, UUID actor, String from, String to, Instant at, UUID clientEventId, Map<String, Object> payload) {
        jdbc.update("""
                INSERT INTO maintenance_activity(id,incident_id,actor_user_id,kind,client_event_id,occurred_at,payload)
                VALUES (?,?,?,'STATE_CHANGE',?,?,?::jsonb)
                """, UUID.randomUUID(), incidentId, actor, clientEventId, Timestamp.from(at), json(payload));
    }

    private UUID userId(Authentication authentication) {
        UUID id = jdbc.query("SELECT id FROM app_users WHERE username=? AND enabled=true",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, authentication.getName());
        if (id == null) throw ApiException.notFound("找不到登入使用者。");
        return id;
    }

    private UUID derivedRequestId(UUID actor, UUID requestId, String operation) {
        return UUID.nameUUIDFromBytes((actor + ":" + operation + ":" + requestId).getBytes(StandardCharsets.UTF_8));
    }

    private void validateMutationId(UUID value) {
        if (value == null) throw ApiException.invalid("clientRequestId 必填，請使用穩定 UUID 以安全重試。");
    }

    private boolean hasRole(Authentication authentication, String role) {
        return authentication != null && authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(value -> value.equals("ROLE_" + role));
    }

    private String role(Authentication authentication) {
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).map(value -> value.replace("ROLE_", ""))
                .filter(Set.of("OPERATOR", "ENGINEER", "ADMIN")::contains).findFirst().orElse("OPERATOR");
    }

    private void requireRole(Authentication authentication, String... roles) {
        if (authentication == null || java.util.Arrays.stream(roles).noneMatch(role -> hasRole(authentication, role)))
            throw ApiException.forbidden("目前帳號沒有執行此維修操作的權限。");
    }

    private String clean(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private String text(Object value) { return value == null ? null : value.toString(); }
    private String json(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (Exception exception) { throw new IllegalStateException("無法儲存維修資料。"); }
    }
    private Map<String, Object> jsonMap(String value) {
        try { return objectMapper.readValue(value, new TypeReference<>() { }); }
        catch (Exception exception) { return Map.of(); }
    }

    public record RequestCreate(String equipmentCode, String description, UUID clientRequestId, UUID incidentId) { }
    public record AcceptRequest(Integer version, UUID clientRequestId) { }
    public record AcceptFromEquipment(String equipmentCode, UUID clientRequestId, UUID incidentId) { }
    public record ResumeRequest(Integer version, UUID clientRequestId) { }
    public record ReviewRequest(Integer version, UUID clientRequestId, List<UUID> occurrenceIds) { }
    public record SplitRequest(Integer version, UUID clientRequestId, List<UUID> occurrenceIds,
            List<UUID> expectedNewOccurrenceIds, UUID targetIncidentId, Integer targetVersion) { }
    public record DeliveryRequest(UUID recordId, Integer version, UUID clientRequestId, DeliveryConfirmation deliveryConfirmation) { }
    public record DeliveryConfirmation(Boolean confirmed) { }
    public record RequestResponse(ApiDtos.IncidentResponse incident, boolean created, UUID requestActivityId,
            List<ApiDtos.IncidentResponse> candidateIncidents, UUID pendingReportId) {
        public RequestResponse(ApiDtos.IncidentResponse incident, boolean created, UUID requestActivityId, List<ApiDtos.IncidentResponse> candidateIncidents) {
            this(incident, created, requestActivityId, candidateIncidents, null);
        }
    }
    public record ResolvePendingRequest(UUID incidentId, Integer version, Boolean createNew) {
        public ResolvePendingRequest(UUID incidentId, Integer version) { this(incidentId,version,false); }
    }
    public record PendingReportView(UUID id, String equipmentCode, String actorName, String description, Instant reportedAt,
                                    UUID resolvedIncidentId, List<RequestCandidate> candidates) { }
    private record PendingReportRow(UUID id, String equipmentCode, UUID actorId, String actorName, String sourceRole,
            UUID clientRequestId, String description, String occurrenceJson, Instant reportedAt, UUID resolvedIncidentId, UUID resolvedActivityId) { }
    public static final class AmbiguousIncidentException extends RuntimeException {
        private final List<RequestCandidate> candidates;
        public AmbiguousIncidentException(List<RequestCandidate> candidates) { super("此設備有多筆未結案事件，請先選擇要追加的事件。"); this.candidates = candidates; }
        public List<RequestCandidate> candidates() { return candidates; }
    }
    public static final class AlarmAssociationRequiredException extends RuntimeException {
        private final List<RequestCandidate> candidates;
        private final List<RequestAlarm> alarms;
        public AlarmAssociationRequiredException(List<RequestCandidate> candidates, List<RequestAlarm> alarms) {
            super("此設備出現尚未關聯至事件的新警報，請先核對警報範圍並明確選擇事件。");
            this.candidates = candidates;
            this.alarms = alarms;
        }
        public List<RequestCandidate> candidates() { return candidates; }
        public List<RequestAlarm> alarms() { return alarms; }
    }
    public record RequestCandidate(UUID id, String incidentNo, String status, int version, String equipmentCode) { }
    public record RequestAlarm(UUID occurrenceId, String code, String title, String severity, Instant raisedAt) { }
    private record AlarmReference(UUID id, UUID occurrenceId) { }
    private record IncidentCandidate(UUID id, String incidentNo, String status, int version) { }
    private record PriorRequest(UUID activityId, UUID incidentId, String payload) { }
    private record LockedIncident(String status, int version, UUID assignedUserId) { }
    private record IncidentIdentity(String status, int version, String equipmentCode) { }
    private record EquipmentEvidence(String operatingState, Instant observedAt, boolean available, boolean fresh, UUID runId, long sequence,
                                     String snapshotIdentity, List<ApiDtos.AlarmResponse> activeAlarms) { }
    private record EquipmentStatusRow(String operatingState, Instant observedAt, boolean fresh, UUID runId, long sequence,
                                      String snapshotIdentity) { }
    private record DeliveryReceipt(UUID recordId) { }
}
