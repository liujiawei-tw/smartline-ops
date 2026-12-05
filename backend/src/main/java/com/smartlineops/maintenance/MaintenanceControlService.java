package com.smartlineops.maintenance;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.chat.AlarmClearService;
import com.smartlineops.monitoring.MonitoringService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 工作台設備控制：伺服器保存預覽與命令回執，重送只查回原結果。 */
@Service
@RequiredArgsConstructor
public class MaintenanceControlService {

    private static final Set<String> CONTROL_ROLES = Set.of("ROLE_ENGINEER", "ROLE_ADMIN");
    private static final long PREVIEW_SECONDS = 120;

    private final MaintenanceService maintenance;
    private final MonitoringService monitoring;
    private final AlarmClearService alarmClear;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public AlarmClearPreview preview(UUID incidentId, AlarmClearPreviewRequest request, Authentication authentication) {
        requireControlRole(authentication);
        validateRequestId(request == null ? null : request.clientRequestId());
        if (request.occurrenceIds() == null || request.occurrenceIds().isEmpty() || request.occurrenceIds().size() > 5
                || request.occurrenceIds().stream().anyMatch(java.util.Objects::isNull)
                || request.occurrenceIds().stream().distinct().count() != request.occurrenceIds().size()) {
            throw ApiException.invalid("請選擇 1 至 5 個不同的作用中警報。");
        }

        UUID actorId = actorId(authentication);
        ApiDtos.IncidentResponse incident = requireOpenIncident(incidentId);
        if (!Set.of("IN_REPAIR", "RESOLVED").contains(incident.status())) {
            throw ApiException.conflict("請先由工程師接手並開始處理，再預覽事件相關警報。");
        }
        ApiDtos.EquipmentDetails equipment = requireFreshEquipment(incident.equipmentCode());
        ensureNoNewAlarmsOnEquipment(incidentId, equipment);
        ApiDtos.IncidentResponse latestIncident = maintenance.getIncident(incidentId);
        if (!latestIncident.equipmentCode().equals(incident.equipmentCode())) throw ApiException.conflict("事件設備已改變，請重新載入。");

        ControlEvent prior = eventByRequest(incidentId, request.clientRequestId());
        if (prior != null) {
            requireSameActor(prior, actorId);
            if (!"ALARM_CLEAR_PREVIEW".equals(text(prior.payload().get("action")))
                    || !stringIds(request.occurrenceIds()).equals(stringList(prior.payload().get("requestedOccurrenceIds")))) {
                throw ApiException.conflict("相同 clientRequestId 已用於不同的操作，請重新確認。");
            }
            if (!Instant.parse(text(prior.payload().get("expiresAt"))).isAfter(Instant.now())) {
                throw ApiException.conflict("警報預覽已逾時，請重新查詢作用中的警報。");
            }
            return previewFrom(prior.payload());
        }

        Map<String, Object> current = alarmClear.preview(incident.equipmentCode(), List.of(), true, incidentId, authentication);
        List<Map<String, Object>> activeForIncident = mapList(current.get("alarms"));
        Map<String, ApiDtos.AlarmResponse> linkedDetails = new LinkedHashMap<>();
        for (ApiDtos.AlarmResponse alarm : maintenance.incidentAlarms(incidentId)) {
            if ("ACTIVE".equals(alarm.status())) linkedDetails.put(alarm.occurrenceId().toString(), alarm);
        }
        Set<String> activeIds = activeForIncident.stream().map(value -> text(value.get("occurrenceId"))).collect(java.util.stream.Collectors.toSet());
        List<AlarmItem> selected = new ArrayList<>();
        for (UUID occurrenceId : request.occurrenceIds()) {
            String id = occurrenceId.toString();
            if (!activeIds.contains(id)) throw ApiException.conflict("所選警報已不在此事件作用中，請重新載入警報清單。");
            ApiDtos.AlarmResponse detail = linkedDetails.get(id);
            if (detail == null) throw ApiException.conflict("所選警報已不在此事件作用中，請重新載入警報清單。");
            selected.add(new AlarmItem(detail.occurrenceId(), detail.code(), detail.title(), detail.severity()));
        }
        if (selected.stream().map(AlarmItem::code).distinct().count() != selected.size()) {
            throw ApiException.conflict("同一故障代碼有多個作用中警報，請分別預覽與確認，避免擴大解除範圍。");
        }

        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(PREVIEW_SECONDS);
        SnapshotIdentity snapshot = snapshotIdentity(incident.equipmentCode());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "ALARM_CLEAR_PREVIEW");
        payload.put("status", "READY");
        payload.put("clientRequestId", request.clientRequestId().toString());
        payload.put("equipmentCode", incident.equipmentCode());
        payload.put("requestedOccurrenceIds", stringIds(request.occurrenceIds()));
        payload.put("baselineOccurrenceIds", activeIds.stream().sorted().toList());
        payload.put("equipmentBaselineOccurrenceIds", equipment.activeAlarms().stream()
                .map(value -> value.occurrenceId().toString()).sorted().toList());
        payload.put("alarms", selected);
        payload.put("snapshotRunId", snapshot.runId() == null ? "" : snapshot.runId().toString());
        payload.put("snapshotSequence", snapshot.sequence());
        payload.put("previewedAt", now.toString());
        payload.put("expiresAt", expiresAt.toString());
        ControlEvent saved = reserveEvent(incidentId, actorId, request.clientRequestId(), payload);
        requireSameActor(saved, actorId);
        if (!"ALARM_CLEAR_PREVIEW".equals(text(saved.payload().get("action")))) {
            throw ApiException.conflict("相同 clientRequestId 已用於不同操作，請重新確認。");
        }
        return previewFrom(saved.payload());
    }

    public ControlReceipt confirmAlarmClear(UUID incidentId, AlarmClearConfirmRequest request, Authentication authentication) {
        requireControlRole(authentication);
        if (request == null || request.previewId() == null) throw ApiException.invalid("previewId 為必填。");
        validateRequestId(request.clientRequestId());
        UUID actorId = actorId(authentication);
        ApiDtos.IncidentResponse incident = requireOpenIncident(incidentId);
        if (!Set.of("IN_REPAIR", "RESOLVED").contains(incident.status())) {
            throw ApiException.conflict("請先由工程師接手並開始處理，再解除事件相關警報。");
        }

        ControlEvent prior = eventByRequest(incidentId, request.clientRequestId());
        if (prior != null) {
            requireSameActor(prior, actorId);
            if (!"ALARM_CLEAR".equals(text(prior.payload().get("action")))
                    || !request.previewId().toString().equals(text(prior.payload().get("previewId")))) {
                throw ApiException.conflict("相同 clientRequestId 已用於不同的操作，請重新確認。");
            }
            return refreshReceipt(prior, incident.equipmentCode());
        }

        ApiDtos.EquipmentDetails equipment = requireFreshEquipment(incident.equipmentCode());
        Map<String, Object> previewPayload = requirePreview(incidentId, request.previewId(), actorId);
        Instant expiresAt = Instant.parse(text(previewPayload.get("expiresAt")));
        if (!expiresAt.isAfter(Instant.now())) throw ApiException.conflict("警報預覽已逾時，請重新查詢作用中的警報。");
        verifySameSnapshotRun(previewPayload, incident.equipmentCode());
        ensureNoNewAlarmsOnEquipment(incidentId, equipment);
        if (previewPayload.get("equipmentBaselineOccurrenceIds") != null &&
                !Set.copyOf(stringList(previewPayload.get("equipmentBaselineOccurrenceIds"))).containsAll(
                        equipment.activeAlarms().stream().map(value -> value.occurrenceId().toString()).toList()))
            throw ApiException.conflict("預覽後設備新增警報，請重新核對。");
        if (previewPayload.get("equipmentBaselineOccurrenceIds") == null &&
                equipment.activeAlarms().stream().anyMatch(value -> !stringList(previewPayload.get("baselineOccurrenceIds")).contains(value.occurrenceId().toString())))
            throw ApiException.conflict("設備警報範圍已變更，請重新預覽。");
        verifyNoUnreviewedAlarms(incidentId, incident.equipmentCode(), authentication, previewPayload);
        refreshPendingReceipts(incidentId, incident.equipmentCode());

        UUID commandId = commandId(actorId, incidentId, "CLEAR_ALARM", request.clientRequestId());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "ALARM_CLEAR");
        payload.put("status", "PENDING");
        payload.put("clientRequestId", request.clientRequestId().toString());
        payload.put("previewId", request.previewId().toString());
        payload.put("equipmentCode", incident.equipmentCode());
        payload.put("targetOccurrenceIds", stringList(previewPayload.get("requestedOccurrenceIds")));
        payload.put("commandId", commandId.toString());
        payload.put("accepted", false);
        payload.put("observed", false);
        payload.put("pending", true);
        payload.put("requestedAt", Instant.now().toString());
        payload.put("initialSnapshotIdentity", snapshotIdentity(incident.equipmentCode()).toString());

        ControlEvent reserved = reserveConfirm(incidentId, request.previewId(), request.clientRequestId(), actorId, payload);
        requireSameActor(reserved, actorId);
        if (!reserved.id().equals(UUID.fromString(text(payload.get("eventId"))))) {
            if ("ALARM_CLEAR".equals(text(reserved.payload().get("action")))
                    && request.previewId().toString().equals(text(reserved.payload().get("previewId"))))
                return refreshReceipt(reserved, incident.equipmentCode());
            throw ApiException.conflict("此警報預覽已由另一筆請求使用，請重新查詢作用中的警報。");
        }

        try {
            List<Map<String, Object>> selected = alarmList(previewPayload.get("alarms"));
            ApiDtos.CommandResponse command = alarmClear.confirm(commandId, incident.equipmentCode(), selected, authentication);
            return finishReceipt(reserved, command, incident.equipmentCode());
        } catch (ApiException exception) {
            boolean uncertain = !"CONFLICT".equals(exception.getCode()) && !"VALIDATION_ERROR".equals(exception.getCode());
            finishFailure(reserved, uncertain ? "PENDING" : "FAILED", exception.getMessage(), incident.equipmentCode());
            throw exception;
        }
    }

    /**
     * 獨立聊天可能沒有維修事件，不能為保存控制回執而捏造案件。
     * 與工作台共用設備交易鎖、在途查詢、快照觀察及回執狀態機。
     */
    public ControlReceipt confirmChatAlarmClear(Map<String, Object> preview, Authentication authentication) {
        requireControlRole(authentication);
        UUID actor = actorId(authentication);
        String equipmentCode = text(preview.get("equipmentCode"));
        UUID previewId;
        Instant previewedAt;
        try {
            previewId = UUID.fromString(text(preview.get("previewId")));
            previewedAt = Instant.parse(text(preview.get("previewedAt")));
        } catch (RuntimeException cause) { throw ApiException.conflict("警報預覽已失效，請重新查詢。"); }
        if (equipmentCode == null || equipmentCode.isBlank()) throw ApiException.invalid("請指定設備。");
        UUID equipmentId = jdbc.query("SELECT id FROM equipment WHERE code=?", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, equipmentCode);
        if (equipmentId == null) throw ApiException.notFound("找不到指定設備。");
        UUID commandId = commandId(actor, equipmentId, "CHAT_CLEAR_ALARM", previewId);
        ControlEvent prior = eventById(commandId);
        if (prior != null) { requireSameActor(prior, actor); return refreshReceipt(prior, equipmentCode); }
        if (!previewedAt.plusSeconds(300).isAfter(Instant.now())) throw ApiException.conflict("警報預覽已逾時，請重新查詢。");
        List<Map<String, Object>> alarms = alarmList(preview.get("alarms"));
        if (alarms.isEmpty() || alarms.size()>5 || alarms.stream().map(value->text(value.get("code"))).distinct().count()!=alarms.size())
            throw ApiException.invalid("請重新預覽 1 至 5 個不同的警報。");
        refreshPendingReceipts(null, equipmentCode);
        Map<String,Object> payload = new LinkedHashMap<>();
        payload.put("action","ALARM_CLEAR"); payload.put("status","PENDING"); payload.put("pending",true);
        payload.put("accepted",false); payload.put("observed",false); payload.put("commandId",commandId.toString());
        payload.put("previewId",previewId.toString()); payload.put("equipmentCode",equipmentCode);
        payload.put("incidentId",text(preview.get("incidentId")) == null ? "" : text(preview.get("incidentId")));
        payload.put("targetOccurrenceIds",alarms.stream().map(value->text(value.get("occurrenceId"))).sorted().toList());
        payload.put("requestedAt",Instant.now().toString());
        boolean[] created = {false};
        ControlEvent reserved = transactionTemplate.execute(tx -> {
            String linkedIncident = text(preview.get("incidentId"));
            UUID linkedIncidentId = linkedIncident == null || linkedIncident.isBlank() ? null : UUID.fromString(linkedIncident);
            if (linkedIncidentId != null) lockIncident(linkedIncidentId);
            lockEquipmentControl(equipmentId);
            ControlEvent existing = eventById(commandId);
            if (existing != null) return existing;
            assertNoPendingEquipment(equipmentId);
            lockSnapshotEvidence();
            ApiDtos.EquipmentDetails equipment = requireFreshEquipment(equipmentCode);
            verifySameSnapshotRun(preview,equipmentCode);
            if (text(preview.get("snapshotRunId")) == null || text(preview.get("snapshotRunId")).isBlank())
                throw ApiException.conflict("警報預覽缺少有效快照，請重新查詢。");
            Set<String> active = equipment.activeAlarms().stream().map(value->value.occurrenceId().toString()).collect(java.util.stream.Collectors.toSet());
            if (!Set.copyOf(stringList(preview.get("equipmentBaselineOccurrenceIds"))).containsAll(active)
                    || !active.containsAll(stringList(payload.get("targetOccurrenceIds"))))
                throw ApiException.conflict("警報範圍已變更，請重新預覽。");
            if (linkedIncidentId != null) {
                UUID incidentId = linkedIncidentId;
                ApiDtos.IncidentResponse incident = requireOpenIncident(incidentId);
                ensureControlStatus(incident);
                ensureNoNewAlarmsOnEquipment(incidentId, equipment);
                if (!equipmentCode.equals(incident.equipmentCode())) throw ApiException.conflict("事件與設備不一致。");
                Set<String> linked = maintenance.incidentAlarms(incidentId).stream().filter(value->"ACTIVE".equals(value.status()))
                        .map(value->value.occurrenceId().toString()).collect(java.util.stream.Collectors.toSet());
                if (!linked.containsAll(stringList(payload.get("targetOccurrenceIds")))) throw ApiException.conflict("警報已不屬於原事件，請重新預覽。");
            }
            payload.put("initialSnapshotIdentity",snapshotIdentity(equipmentCode).toString());
            jdbc.update("""
                    INSERT INTO equipment_control_receipts(id,equipment_id,actor_user_id,actor_username_snapshot,payload)
                    VALUES (?,?,?,?,?::jsonb)
                    """,commandId,equipmentId,actor,username(actor),json(payload));
            created[0]=true;
            return eventById(commandId);
        });
        requireSameActor(reserved, actor);
        if (!created[0]) return refreshReceipt(reserved,equipmentCode);
        try { return finishReceipt(reserved,alarmClear.confirm(commandId,equipmentCode,alarms,authentication),equipmentCode); }
        catch (ApiException cause) {
            boolean uncertain = !"CONFLICT".equals(cause.getCode()) && !"VALIDATION_ERROR".equals(cause.getCode());
            return finishFailure(reserved,uncertain?"PENDING":"FAILED",cause.getMessage(),equipmentCode);
        }
    }

    public ControlReceipt restore(UUID incidentId, RestoreRequest request, Authentication authentication) {
        requireControlRole(authentication);
        if (request == null || !Boolean.TRUE.equals(request.confirmed())) throw ApiException.invalid("請明確確認已查看目前設備狀態後再恢復運轉。");
        validateRequestId(request.clientRequestId());
        UUID actorId = actorId(authentication);
        ApiDtos.IncidentResponse incident = requireOpenIncident(incidentId);
        if (!Set.of("IN_REPAIR", "RESOLVED").contains(incident.status())) {
            throw ApiException.conflict("請先由工程師接手並開始處理，再恢復設備運轉。");
        }
        if ("RESOLVED".equals(incident.status())) {
            UUID latestRecordId = maintenance.latestRecordId(incidentId);
            if (latestRecordId == null || !"RESOLVED".equals(maintenance.getRecord(latestRecordId).result())) {
                throw ApiException.conflict("最新維修紀錄尚未確認故障排除，不能恢復運轉作為交付。");
            }
        }
        ControlEvent prior = eventByRequest(incidentId, request.clientRequestId());
        if (prior != null) {
            requireSameActor(prior, actorId);
            if (!"RESTORE_OPERATION".equals(text(prior.payload().get("action")))) {
                throw ApiException.conflict("相同 clientRequestId 已用於不同的操作，請重新確認。");
            }
            return refreshReceipt(prior, incident.equipmentCode());
        }

        ApiDtos.EquipmentDetails equipment = requireFreshEquipment(incident.equipmentCode());
        if (!equipment.activeAlarms().isEmpty()) throw ApiException.conflict("設備仍有作用中警報，請先解除警報並重新確認目前狀態。");
        if (!"STOPPED".equals(equipment.operatingState())) {
            throw ApiException.conflict("設備目前不是停止狀態，請重新確認監控資訊；不需要重複送出恢復命令。");
        }
        refreshPendingReceipts(incidentId, incident.equipmentCode());

        UUID commandId = commandId(actorId, incidentId, "RESTORE_OPERATION", request.clientRequestId());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "RESTORE_OPERATION");
        payload.put("status", "PENDING");
        payload.put("clientRequestId", request.clientRequestId().toString());
        payload.put("equipmentCode", incident.equipmentCode());
        payload.put("commandId", commandId.toString());
        payload.put("accepted", false);
        payload.put("observed", false);
        payload.put("pending", true);
        payload.put("requestedAt", Instant.now().toString());
        payload.put("initialSnapshotIdentity", snapshotIdentity(incident.equipmentCode()).toString());
        ControlEvent reserved = reserveOperation(incidentId, actorId, request.clientRequestId(), payload);
        requireSameActor(reserved, actorId);
        if (!reserved.id().equals(UUID.fromString(text(payload.get("eventId"))))) {
            if ("RESTORE_OPERATION".equals(text(reserved.payload().get("action")))) return refreshReceipt(reserved, incident.equipmentCode());
            throw ApiException.conflict("此設備已有待確認的控制操作，請先重新讀取設備狀態。");
        }

        try {
            ApiDtos.CommandResponse command = alarmClear.restore(commandId, incident.equipmentCode(), authentication);
            return finishReceipt(reserved, command, incident.equipmentCode());
        } catch (ApiException exception) {
            boolean uncertain = !"CONFLICT".equals(exception.getCode()) && !"VALIDATION_ERROR".equals(exception.getCode());
            finishFailure(reserved, uncertain ? "PENDING" : "FAILED", exception.getMessage(), incident.equipmentCode());
            throw exception;
        }
    }

    private ControlReceipt finishReceipt(ControlEvent reserved, ApiDtos.CommandResponse command, String equipmentCode) {
        Map<String, Object> payload = new LinkedHashMap<>(reserved.payload());
        payload.put("accepted", command.accepted());
        payload.put("acceptanceUnknown", false);
        payload.put("commandId", command.commandId().toString());
        payload.put("acceptedAt", Instant.now().toString());
        payload.put("message", "命令已送出，等待新的設備快照確認結果。");
        payload.put("status", "PENDING");
        payload.put("pending", true);
        payload.put("finishedAt", Instant.now().toString());
        return refreshReceipt(updatePendingReceipt(reserved,payload), equipmentCode);
    }

    private ControlReceipt finishFailure(ControlEvent reserved, String status, String message, String equipmentCode) {
        Map<String, Object> payload = new LinkedHashMap<>(reserved.payload());
        payload.put("status", status);
        payload.put("accepted", false);
        payload.put("acceptanceUnknown", "PENDING".equals(status));
        payload.put("observed", false);
        payload.put("pending", "PENDING".equals(status));
        payload.put("message", status.equals("PENDING")
                ? "命令結果尚不確定；請先查看設備最新狀態，系統不會盲目重送。"
                : "設備狀態已改變，命令未送出；請重新預覽並確認。 ");
        payload.put("errorMessage", message);
        return refreshReceipt(updatePendingReceipt(reserved,payload), equipmentCode);
    }

    // 同一回執可能由 HTTP 回覆、工作台輪詢及交付同時更新；只以原 JSON 版本做 CAS。
    private ControlEvent updatePendingReceipt(ControlEvent event, Map<String,Object> next) {
        String before=json(event.payload()), after=json(next);
        int changed=jdbc.update("""
                UPDATE maintenance_activity SET payload=?::jsonb
                 WHERE id=? AND kind='CONTROL_ACTION' AND payload=?::jsonb AND payload->>'status'='PENDING'
                """,after,event.id(),before);
        if(changed==0)jdbc.update("""
                UPDATE equipment_control_receipts SET payload=?::jsonb
                 WHERE id=? AND payload=?::jsonb AND payload->>'status'='PENDING'
                """,after,event.id(),before);
        ControlEvent current=eventById(event.id());
        if(current==null)throw ApiException.conflict("控制回執不存在，請重新載入。");
        return current;
    }

    private ControlReceipt refreshReceipt(ControlEvent event, String equipmentCode) {
        ControlEvent current=eventById(event.id());
        if(current==null)throw ApiException.conflict("控制回執不存在，請重新載入。");
        Map<String,Object> payload=new LinkedHashMap<>(current.payload());
        if("PENDING".equals(text(payload.get("status")))){
            boolean accepted=Boolean.TRUE.equals(payload.get("accepted"));
            String requested=text(payload.get("requestedAt"));
            String outcome=text(payload.get("industrialOutcome"));
            SnapshotIdentity snapshot=snapshotIdentity(equipmentCode);
            boolean changedRun=outcome!=null && snapshot.runId()!=null
                    && !snapshot.runId().toString().equals(text(payload.get("receiptRunId")));
            // 尚在正常送出期間不封存；回覆遺失或後端中斷則以同 ID 查詢／封存。
            if(changedRun || outcome==null && (accepted || requested==null || !Instant.parse(requested).plusSeconds(15).isAfter(Instant.now()))) {
                String id=text(payload.get("commandId"));
                var evidence=id==null?null:alarmClear.reconcileCommand(UUID.fromString(id));
                if(evidence!=null){
                    payload.put("industrialOutcome",evidence.outcome());
                    payload.put("receiptRunId",evidence.runId().toString());
                    payload.put("receiptSequence",evidence.sequence());
                    payload.put("accepted","APPLIED".equals(evidence.outcome()));
                    payload.put("acceptanceUnknown","SEALED".equals(evidence.outcome()));
                    payload.put("message","已核對工業端回執，等待其後的新設備快照。");
                    current=updatePendingReceipt(current,payload);
                }
            }
            final UUID receiptId=current.id();
            // 與 snapshot 更新共用 run row 鎖，確保序號、作用中警報及運轉狀態是同一份證據。
            return transactionTemplate.execute(tx->{
                jdbc.query("SELECT current_run_id FROM industrial_run_state WHERE singleton_id=1 FOR UPDATE",rs->null);
                ControlEvent latestReceipt=eventById(receiptId);
                if(latestReceipt==null)throw ApiException.conflict("控制回執不存在，請重新載入。");
                Map<String,Object> next=new LinkedHashMap<>(latestReceipt.payload());
                ApiDtos.EquipmentDetails equipment=monitoring.equipment(equipmentCode);
                SnapshotIdentity now=snapshotIdentity(equipmentCode);
                String terminal=text(next.get("industrialOutcome"));
                if("PENDING".equals(text(next.get("status"))) && Set.of("APPLIED","SEALED").contains(terminal==null?"":terminal)
                        && !equipment.stale() && now.runId()!=null && now.sequence()!=null
                        && now.runId().toString().equals(text(next.get("receiptRunId")))
                        && next.get("receiptSequence") instanceof Number barrier && now.sequence()>barrier.longValue()){
                    boolean applied="APPLIED".equals(terminal);
                    boolean observed=applied && expectedStateObserved(next,equipment);
                    next.put("status",observed?"OBSERVED":"NOT_OBSERVED");
                    next.put("accepted",applied);next.put("observed",observed);next.put("pending",false);
                    next.put("observedAt",equipment.observedAt().toString());
                    next.put("observedSnapshotIdentity",now.toString());
                    next.put("message",observed?"工業端已保存命令，後續設備快照符合確認結果。":
                            applied?"命令已受理，但後續設備狀態未符合預期，請重新核對。":
                            "原命令已封存，無法證實是否曾執行；已取得封存後的新快照，請核對目前狀態後再操作。");
                    latestReceipt=updatePendingReceipt(latestReceipt,next);
                }
                return receiptFrom(latestReceipt.payload(),equipment);
            });
        }
        return receiptFrom(payload,monitoring.equipment(equipmentCode));
    }

    private boolean expectedStateObserved(Map<String, Object> payload, ApiDtos.EquipmentDetails latest) {
        String action = text(payload.get("action"));
        if ("RESTORE_OPERATION".equals(action)) return "RUNNING".equals(latest.operatingState()) && latest.activeAlarms().isEmpty();
        if ("ALARM_CLEAR".equals(action)) {
            Set<String> active = latest.activeAlarms().stream().map(value -> value.occurrenceId().toString()).collect(java.util.stream.Collectors.toSet());
            return stringList(payload.get("targetOccurrenceIds")).stream().noneMatch(active::contains);
        }
        return false;
    }

    private void refreshPendingReceipts(UUID incidentId, String equipmentCode) {
        if (refreshPendingForWorkflow(incidentId, equipmentCode)) {
            throw ApiException.conflict("上一筆設備控制尚未確認結果，請等待下一筆有效快照後再操作。");
        }
    }

    /** Refreshes durable control receipts from the latest snapshot before workflow decisions are presented. */
    public boolean refreshPendingForWorkflow(UUID incidentId, String equipmentCode) {
        // 案件寫入交易只檢查持久回執，不在持有案件鎖時呼叫工業 HTTP 或反向取得 run 鎖。
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            UUID equipmentId=jdbc.query("SELECT id FROM equipment WHERE code=?",rs->rs.next()?rs.getObject(1,UUID.class):null,equipmentCode);
            if(equipmentId==null)throw ApiException.notFound("找不到設備。");
            lockEquipmentControl(equipmentId);
            return hasPendingForEquipment(equipmentCode);
        }
        List<ControlEvent> pending = jdbc.query("""
                SELECT a.id,a.incident_id,a.actor_user_id,a.payload::text FROM maintenance_activity a
                  JOIN maintenance_incidents i ON i.id=a.incident_id
                  JOIN equipment e ON e.id=i.equipment_id
                 WHERE e.code=? AND a.kind='CONTROL_ACTION' AND a.payload->>'status'='PENDING'
                   AND a.payload->>'action' IN ('ALARM_CLEAR','RESTORE_OPERATION')
                 ORDER BY a.occurred_at,a.id
                """, (rs, row) -> new ControlEvent(rs.getObject("id", UUID.class), rs.getObject("incident_id",UUID.class),
                rs.getObject("actor_user_id", UUID.class), readMap(rs.getString("payload"))), equipmentCode);
        pending = new ArrayList<>(pending);
        pending.addAll(jdbc.query("""
                SELECT c.id,c.actor_user_id,c.payload::text FROM equipment_control_receipts c
                JOIN equipment e ON e.id=c.equipment_id WHERE e.code=? AND c.payload->>'status'='PENDING'
                """, (rs,row)->new ControlEvent(rs.getObject("id",UUID.class),null,rs.getObject("actor_user_id",UUID.class),readMap(rs.getString("payload"))),equipmentCode));
        for (ControlEvent event : pending) refreshReceipt(event, equipmentCode);
        return hasPendingForEquipment(equipmentCode);
    }

    private boolean hasPendingForEquipment(String equipmentCode) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM maintenance_activity a JOIN maintenance_incidents i ON i.id=a.incident_id
                       JOIN equipment e ON e.id=i.equipment_id
                       WHERE e.code=? AND a.kind='CONTROL_ACTION' AND a.payload->>'status'='PENDING'
                         AND a.payload->>'action' IN ('ALARM_CLEAR','RESTORE_OPERATION'))
                    OR EXISTS(SELECT 1 FROM equipment_control_receipts c JOIN equipment e ON e.id=c.equipment_id
                       WHERE e.code=? AND c.payload->>'status'='PENDING')
                """,Boolean.class,equipmentCode,equipmentCode));
    }

    private ControlEvent reserveEvent(UUID incidentId, UUID actorId, UUID requestId, Map<String, Object> payload) {
        String eventId = UUID.randomUUID().toString();
        payload.put("eventId", eventId);
        if ("ALARM_CLEAR_PREVIEW".equals(text(payload.get("action")))) payload.put("previewId", eventId);
        String json = json(payload);
        try {
            jdbc.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,actor_username_snapshot,kind,client_event_id,occurred_at,payload)
                    VALUES (?,?,?,?,'CONTROL_ACTION',?,?,?::jsonb)
                    ON CONFLICT (incident_id,client_event_id) WHERE client_event_id IS NOT NULL DO NOTHING
                    """, UUID.fromString(text(payload.get("eventId"))), incidentId, actorId, username(actorId), requestId,
                    Timestamp.from(Instant.now()), json);
        } catch (DataIntegrityViolationException exception) {
            // Resolve the same stable request below; other integrity errors remain visible.
        }
        ControlEvent event = eventByRequest(incidentId, requestId);
        if (event == null) throw ApiException.conflict("操作紀錄未能保存，請重新讀取案件後再試。");
        return event;
    }

    private ControlEvent reserveConfirm(UUID incidentId, UUID previewId, UUID requestId, UUID actorId, Map<String, Object> payload) {
        payload.put("eventId", UUID.randomUUID().toString());
        ControlEvent reserved = transactionTemplate.execute(status -> {
            lockIncident(incidentId);
            ControlEvent existing = eventByRequest(incidentId, requestId);
            if (existing != null) return existing;
            ControlEvent preview = eventByIdForUpdate(incidentId, previewId);
            if (preview == null || !"ALARM_CLEAR_PREVIEW".equals(text(preview.payload().get("action")))) {
                throw ApiException.notFound("找不到此事件的警報預覽。");
            }
            requireSameActor(preview, actorId);
            if (!"READY".equals(text(preview.payload().get("status")))) {
                throw ApiException.conflict("警報預覽已使用，請重新查詢目前作用中的警報。");
            }
            String previewExpiry = text(preview.payload().get("expiresAt"));
            if (previewExpiry == null || !Instant.parse(previewExpiry).isAfter(Instant.now())) {
                throw ApiException.conflict("警報預覽已逾時，請重新查詢作用中的警報。");
            }
            ensureNoPendingControl(incidentId);
            // 預留命令時持鎖重新核對，避免之前的案件或設備狀態已經失效。
            ApiDtos.IncidentResponse incident = requireOpenIncident(incidentId);
            ensureControlStatus(incident);
            lockSnapshotEvidence();
            ApiDtos.EquipmentDetails equipment = requireFreshEquipment(incident.equipmentCode());
            verifySameSnapshotRun(preview.payload(), incident.equipmentCode());
            ensureNoNewAlarmsOnEquipment(incidentId, equipment);
            Set<String> active = equipment.activeAlarms().stream().map(value -> value.occurrenceId().toString())
                    .collect(java.util.stream.Collectors.toSet());
            if (preview.payload().get("equipmentBaselineOccurrenceIds") == null
                    || !Set.copyOf(stringList(preview.payload().get("equipmentBaselineOccurrenceIds"))).containsAll(active)
                    || !active.containsAll(stringList(payload.get("targetOccurrenceIds"))))
                throw ApiException.conflict("警報範圍已變更，請重新預覽。");
            Set<String> linked = maintenance.incidentAlarms(incidentId).stream().filter(value -> "ACTIVE".equals(value.status()))
                    .map(value -> value.occurrenceId().toString()).collect(java.util.stream.Collectors.toSet());
            if (!linked.containsAll(stringList(payload.get("targetOccurrenceIds"))))
                throw ApiException.conflict("警報已不屬於此事件，請重新預覽。");
            payload.put("initialSnapshotIdentity",snapshotIdentity(incident.equipmentCode()).toString());
            String payloadJson = json(payload);
            jdbc.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,actor_username_snapshot,kind,client_event_id,occurred_at,payload)
                    VALUES (?,?,?,?,'CONTROL_ACTION',?,?,?::jsonb)
                    ON CONFLICT (incident_id,client_event_id) WHERE client_event_id IS NOT NULL DO NOTHING
                    """, UUID.fromString(text(payload.get("eventId"))), incidentId, actorId, username(actorId), requestId,
                    Timestamp.from(Instant.now()), payloadJson);
            ControlEvent created = eventByRequest(incidentId, requestId);
            if (created == null) throw ApiException.conflict("控制回執未能保存，請重新讀取案件後再試。");
            Map<String, Object> consumed = new LinkedHashMap<>(preview.payload());
            consumed.put("status", "CONFIRMING");
            consumed.put("confirmationRequestId", requestId.toString());
            savePayload(preview.id(), consumed);
            return created;
        });
        return reserved;
    }

    private ControlEvent reserveOperation(UUID incidentId, UUID actorId, UUID requestId, Map<String, Object> payload) {
        payload.put("eventId", UUID.randomUUID().toString());
        ControlEvent reserved = transactionTemplate.execute(status -> {
            lockIncident(incidentId);
            ControlEvent existing = eventByRequest(incidentId, requestId);
            if (existing != null) return existing;
            ensureNoPendingControl(incidentId);
            ApiDtos.IncidentResponse incident = requireOpenIncident(incidentId);
            ensureControlStatus(incident);
            lockSnapshotEvidence();
            ApiDtos.EquipmentDetails equipment = requireFreshEquipment(incident.equipmentCode());
            if (!equipment.activeAlarms().isEmpty() || !"STOPPED".equals(equipment.operatingState()))
                throw ApiException.conflict("設備狀態已變更，請重新核對後再恢復運轉。");
            if ("RESOLVED".equals(incident.status())) {
                UUID recordId=maintenance.latestRecordId(incidentId);
                if(recordId==null || !"RESOLVED".equals(maintenance.getRecord(recordId).result()))
                    throw ApiException.conflict("目前維修成果尚未確認排除。");
            }
            payload.put("initialSnapshotIdentity",snapshotIdentity(incident.equipmentCode()).toString());
            jdbc.update("""
                    INSERT INTO maintenance_activity(id,incident_id,actor_user_id,actor_username_snapshot,kind,client_event_id,occurred_at,payload)
                    VALUES (?,?,?,?,'CONTROL_ACTION',?,?,?::jsonb)
                    ON CONFLICT (incident_id,client_event_id) WHERE client_event_id IS NOT NULL DO NOTHING
                    """, UUID.fromString(text(payload.get("eventId"))), incidentId, actorId, username(actorId), requestId,
                    Timestamp.from(Instant.now()), json(payload));
            ControlEvent created = eventByRequest(incidentId, requestId);
            if (created == null) throw ApiException.conflict("控制回執未能保存，請重新讀取案件後再試。");
            return created;
        });
        return reserved;
    }

    private void ensureNoPendingControl(UUID incidentId) {
        UUID equipmentId = jdbc.query("SELECT equipment_id FROM maintenance_incidents WHERE id=?",
                rs -> rs.next() ? rs.getObject(1,UUID.class) : null,incidentId);
        if (equipmentId == null) throw ApiException.notFound("找不到設備。");
        // 以設備而非工單序列化命令預留，獨立異常不能繞過在途控制。
        lockEquipmentControl(equipmentId);
        assertNoPendingEquipment(equipmentId);
    }

    private void lockEquipmentControl(UUID equipmentId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs -> null,"equipment-control:"+equipmentId);
    }

    private void assertNoPendingEquipment(UUID equipmentId) {
        Integer pending = jdbc.queryForObject("""
                SELECT count(*) FROM maintenance_activity a JOIN maintenance_incidents i ON i.id=a.incident_id
                 WHERE i.equipment_id=? AND a.kind='CONTROL_ACTION' AND a.payload->>'status'='PENDING'
                   AND a.payload->>'action' IN ('ALARM_CLEAR','RESTORE_OPERATION')
                """, Integer.class, equipmentId);
        boolean chatPending = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM equipment_control_receipts WHERE equipment_id=? AND payload->>'status'='PENDING')
                """,Boolean.class,equipmentId));
        if (chatPending || pending != null && pending > 0) throw ApiException.conflict("上一筆設備控制尚未確認結果，請等待下一筆有效快照後再操作。");
    }

    private void lockIncident(UUID incidentId) {
        UUID locked = jdbc.query("SELECT id FROM maintenance_incidents WHERE id=? FOR UPDATE",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, incidentId);
        if (locked == null) throw ApiException.notFound("找不到指定維修事件。");
    }

    private void verifyNoUnreviewedAlarms(UUID incidentId, String equipmentCode, Authentication authentication,
                                           Map<String, Object> previewPayload) {
        Map<String, Object> current = alarmClear.preview(equipmentCode, List.of(), true, incidentId, authentication);
        Set<String> currentIds = mapList(current.get("alarms")).stream().map(value -> text(value.get("occurrenceId")))
                .collect(java.util.stream.Collectors.toSet());
        Set<String> baselineIds = Set.copyOf(stringList(previewPayload.get("baselineOccurrenceIds")));
        if (!baselineIds.containsAll(currentIds)) throw ApiException.conflict("預覽後出現新作用中警報，請重新確認解除範圍。");
        List<String> selected = stringList(previewPayload.get("requestedOccurrenceIds"));
        if (!currentIds.containsAll(selected)) throw ApiException.conflict("預覽中的警報已改變，請重新查詢作用中的警報。");
    }

    private void ensureNoNewAlarmsOnEquipment(UUID incidentId, ApiDtos.EquipmentDetails equipment) {
        Set<String> linked = maintenance.incidentAlarms(incidentId).stream().filter(value -> "ACTIVE".equals(value.status()))
                .map(value -> value.occurrenceId().toString()).collect(java.util.stream.Collectors.toSet());
        List<String> newActive = equipment.activeAlarms().stream()
                .filter(value -> !linked.contains(value.occurrenceId().toString()))
                .filter(value -> {
                    if (value.incidentId() == null) return true;
                    Integer owned = jdbc.queryForObject("""
                            SELECT count(*) FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id
                             WHERE i.id=? AND e.code=? AND i.status<>'CLOSED'
                            """, Integer.class, value.incidentId(), equipment.code());
                    return owned == null || owned == 0;
                }).map(value -> value.occurrenceId().toString()).toList();
        if (!newActive.isEmpty()) {
            throw ApiException.conflict("設備另有尚未關聯此事件的新作用中警報；請先重新核對設備與案件，再操作控制。");
        }
    }

    private Map<String, Object> requirePreview(UUID incidentId, UUID previewId, UUID actorId) {
        ControlEvent event = eventById(incidentId, previewId);
        if (event == null) throw ApiException.notFound("找不到此事件的警報預覽。");
        requireSameActor(event, actorId);
        return event.payload();
    }

    private void ensureControlStatus(ApiDtos.IncidentResponse incident) {
        if (!Set.of("IN_REPAIR","RESOLVED").contains(incident.status()))
            throw ApiException.conflict("事件已離開可控制狀態，請回工作台重新核對。");
    }

    private void lockSnapshotEvidence() {
        jdbc.query("SELECT current_run_id FROM industrial_run_state WHERE singleton_id=1 FOR UPDATE", rs -> null);
    }

    private ApiDtos.IncidentResponse requireOpenIncident(UUID incidentId) {
        ApiDtos.IncidentResponse incident = maintenance.getIncident(incidentId);
        if ("CLOSED".equals(incident.status())) throw ApiException.conflict("此事件已結案，不能再操作設備；若故障復發，請建立新報修。");
        return incident;
    }

    private ApiDtos.EquipmentDetails requireFreshEquipment(String equipmentCode) {
        ApiDtos.EquipmentDetails equipment = monitoring.equipment(equipmentCode);
        if (equipment.stale() || equipment.observedAt() == null) {
            throw ApiException.conflict("設備監控資料已逾時，請等候新的有效快照後再操作。");
        }
        return equipment;
    }

    private void verifySameSnapshotRun(Map<String, Object> preview, String equipmentCode) {
        SnapshotIdentity current = snapshotIdentity(equipmentCode);
        String previewRunId = text(preview.get("snapshotRunId"));
        if (previewRunId == null || previewRunId.isBlank() || current.runId() == null
                || !previewRunId.equals(current.runId().toString())) {
            throw ApiException.conflict("設備監控已重新啟動，舊警報預覽失效；請重新查詢。");
        }
    }

    private AlarmClearPreview previewFrom(Map<String, Object> payload) {
        List<AlarmItem> alarms = new ArrayList<>();
        for (Map<String, Object> alarm : mapList(payload.get("alarms"))) {
            alarms.add(new AlarmItem(UUID.fromString(text(alarm.get("occurrenceId"))), text(alarm.get("code")),
                    text(alarm.get("title")), text(alarm.get("severity"))));
        }
        return new AlarmClearPreview(UUID.fromString(text(payload.get("previewId"))), text(payload.get("equipmentCode")),
                alarms, Instant.parse(text(payload.get("expiresAt"))));
    }

    private ControlReceipt receiptFrom(Map<String, Object> payload, ApiDtos.EquipmentDetails equipment) {
        boolean accepted = Boolean.TRUE.equals(payload.get("accepted"));
        boolean observed = Boolean.TRUE.equals(payload.get("observed"));
        boolean pending = Boolean.TRUE.equals(payload.get("pending"));
        String commandId = text(payload.get("commandId"));
        String message = text(payload.get("message"));
        return new ControlReceipt(commandId == null ? null : UUID.fromString(commandId), accepted, observed, pending,
                text(payload.get("status")), message, new EquipmentEvidence(equipment.operatingState(), equipment.observedAt(),
                snapshotIdentity(equipment.code()).toString(), equipment.activeAlarms().size(), equipment.stale()));
    }

    private ControlEvent eventByRequest(UUID incidentId, UUID requestId) {
        return jdbc.query("""
                SELECT id,actor_user_id,payload::text FROM maintenance_activity
                 WHERE incident_id=? AND kind='CONTROL_ACTION' AND client_event_id=?
                """, rs -> rs.next() ? new ControlEvent(rs.getObject("id", UUID.class), incidentId,
                rs.getObject("actor_user_id", UUID.class), readMap(rs.getString("payload"))) : null, incidentId, requestId);
    }

    private ControlEvent eventById(UUID incidentId, UUID id) {
        return jdbc.query("""
                SELECT id,actor_user_id,payload::text FROM maintenance_activity
                 WHERE incident_id=? AND id=? AND kind='CONTROL_ACTION'
                """, rs -> rs.next() ? new ControlEvent(rs.getObject("id", UUID.class), incidentId,
                rs.getObject("actor_user_id", UUID.class), readMap(rs.getString("payload"))) : null, incidentId, id);
    }

    private ControlEvent eventByIdForUpdate(UUID incidentId, UUID id) {
        return jdbc.query("""
                SELECT id,actor_user_id,payload::text FROM maintenance_activity
                 WHERE incident_id=? AND id=? AND kind='CONTROL_ACTION' FOR UPDATE
                """, rs -> rs.next() ? new ControlEvent(rs.getObject("id", UUID.class), incidentId,
                rs.getObject("actor_user_id", UUID.class), readMap(rs.getString("payload"))) : null, incidentId, id);
    }

    private ControlEvent eventById(UUID id) {
        ControlEvent activity = jdbc.query("""
                SELECT incident_id,actor_user_id,payload::text FROM maintenance_activity
                 WHERE id=? AND kind='CONTROL_ACTION'
                """, rs -> rs.next() ? new ControlEvent(id, rs.getObject("incident_id", UUID.class),
                rs.getObject("actor_user_id", UUID.class), readMap(rs.getString("payload"))) : null, id);
        if (activity != null) return activity;
        return jdbc.query("SELECT actor_user_id,payload::text FROM equipment_control_receipts WHERE id=?",
                rs -> rs.next() ? new ControlEvent(id,null,rs.getObject("actor_user_id",UUID.class),readMap(rs.getString("payload"))) : null,id);
    }

    private void savePayload(UUID eventId, Map<String, Object> payload) {
        int count=jdbc.update("UPDATE maintenance_activity SET payload=?::jsonb WHERE id=? AND kind='CONTROL_ACTION'", json(payload), eventId);
        if(count==0)jdbc.update("UPDATE equipment_control_receipts SET payload=?::jsonb WHERE id=?",json(payload),eventId);
    }

    private SnapshotIdentity snapshotIdentity(String equipmentCode) {
        return jdbc.query("""
                SELECT s.run_id,s.sequence FROM equipment_status s JOIN equipment e ON e.id=s.equipment_id WHERE e.code=?
                """, rs -> rs.next() ? new SnapshotIdentity(rs.getObject("run_id", UUID.class), rs.getLong("sequence"))
                : new SnapshotIdentity(null, null), equipmentCode);
    }

    private UUID actorId(Authentication authentication) {
        UUID id = jdbc.query("SELECT id FROM app_users WHERE username=? AND enabled=true",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, authentication.getName());
        if (id == null) throw ApiException.forbidden("登入帳號已失效，請重新登入。");
        return id;
    }

    private String username(UUID id) {
        return jdbc.query("SELECT username FROM app_users WHERE id=?", rs -> rs.next() ? rs.getString(1) : "已刪除帳號", id);
    }

    private void requireSameActor(ControlEvent event, UUID actorId) {
        if (!actorId.equals(event.actorId())) throw ApiException.forbidden("此控制預覽或回執屬於另一位使用者。");
    }

    private void requireControlRole(Authentication authentication) {
        if (authentication == null || authentication.getAuthorities().stream().map(value -> value.getAuthority()).noneMatch(CONTROL_ROLES::contains)) {
            throw ApiException.forbidden("設備控制需要維修工程師或管理者權限。");
        }
    }

    private void validateRequestId(UUID requestId) {
        if (requestId == null) throw ApiException.invalid("clientRequestId 必填，請使用穩定的 UUID 重試同一操作。");
    }

    private UUID commandId(UUID actorId, UUID incidentId, String action, UUID clientRequestId) {
        String identity = actorId + ":" + incidentId + ":" + action + ":" + clientRequestId;
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }

    private String json(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (Exception exception) { throw ApiException.unavailable("控制回執無法保存，請重新載入案件狀態。"); }
    }

    private Map<String, Object> readMap(String json) {
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception exception) { throw ApiException.unavailable("控制回執資料無法讀取，請聯絡管理者檢查。"); }
    }

    private List<Map<String, Object>> mapList(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) if (item instanceof Map<?, ?> map) {
            Map<String, Object> typed = new LinkedHashMap<>();
            map.forEach((key, val) -> typed.put(String.valueOf(key), val));
            result.add(typed);
        }
        return result;
    }

    private List<Map<String, Object>> alarmList(Object value) {
        return mapList(value).stream().map(alarm -> Map.<String, Object>of("code", text(alarm.get("code")),
                "occurrenceId", text(alarm.get("occurrenceId")))).toList();
    }

    private List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        return list.stream().filter(java.util.Objects::nonNull).map(String::valueOf).toList();
    }

    private List<String> stringIds(List<UUID> ids) { return ids.stream().map(UUID::toString).sorted().toList(); }
    private String text(Object value) { return value == null ? null : value.toString(); }

    public record AlarmClearPreviewRequest(List<UUID> occurrenceIds, UUID clientRequestId) { }
    public record AlarmClearConfirmRequest(UUID previewId, UUID clientRequestId) { }
    public record RestoreRequest(UUID clientRequestId, Boolean confirmed) { }
    public record AlarmItem(UUID occurrenceId, String code, String title, String severity) { }
    public record AlarmClearPreview(UUID previewId, String equipmentCode, List<AlarmItem> alarms, Instant expiresAt) { }
    public record EquipmentEvidence(String operatingState, Instant observedAt, String snapshotIdentity,
                                    int activeAlarmCount, boolean stale) { }
    public record ControlReceipt(UUID commandId, boolean accepted, boolean observed, boolean pending,
                                 String status, String message, EquipmentEvidence equipment) { }

    private record SnapshotIdentity(UUID runId, Long sequence) {
        @Override public String toString() { return (runId == null ? "unknown" : runId.toString()) + ":" + (sequence == null ? "unknown" : sequence); }
    }
    private record ControlEvent(UUID id, UUID incidentId, UUID actorId, Map<String, Object> payload) { }
}
