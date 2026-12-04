package com.smartlineops.monitoring;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.smartlineops.api.ApiException;
import com.smartlineops.auth.DatabaseUserDetails;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Slf4j
@Component
@RequiredArgsConstructor
public class MonitoringEventHub {

    private final JdbcTemplate jdbcTemplate;
    private final Map<SseEmitter, DatabaseUserDetails> clients = new ConcurrentHashMap<>();
    private Map<String,String> maintenanceStamps = Map.of();

    public SseEmitter subscribe(Object snapshot, Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DatabaseUserDetails principal)) {
            throw ApiException.forbidden("請先登入再訂閱監控資料。");
        }
        SseEmitter emitter = new SseEmitter(0L);
        clients.put(emitter, principal);
        emitter.onCompletion(() -> clients.remove(emitter));
        emitter.onTimeout(() -> clients.remove(emitter));
        emitter.onError(error -> clients.remove(emitter));
        send(emitter, "snapshot", snapshot);
        return emitter;
    }

    public void publish(String name, Object payload) {
        for (SseEmitter client : clients.keySet()) {
            send(client, name, payload);
        }
    }

    @Scheduled(fixedDelayString = "#{@smartLineOpsProperties.monitoring.sseHeartbeatSeconds * 1000}")
    public void heartbeat() {
        for (SseEmitter client : clients.keySet()) {
            send(client, "heartbeat", Map.of("observedAt", Instant.now()));
        }
    }

    /** 以已提交的 DB 摘要偵測 REST/Chat/MCP 共用工作流變化；不廣播草稿或活動正文。 */
    @Scheduled(fixedDelay=3000)
    public synchronized void maintenanceChanges() {
        if (clients.isEmpty()) { maintenanceStamps = Map.of(); return; }
        try {
            Map<String,String> current = new java.util.LinkedHashMap<>();
            jdbcTemplate.query("""
                    SELECT e.code,
                        COALESCE((SELECT string_agg(i.id::text||':'||i.version||':'||i.status||':'||
                            (SELECT count(*) FROM maintenance_activity a WHERE a.incident_id=i.id)||':'||
                            (SELECT count(*) FROM maintenance_activity a WHERE a.incident_id=i.id AND a.kind='CONTROL_ACTION' AND a.payload->>'status'='PENDING'),
                            ',' ORDER BY i.id) FROM maintenance_incidents i WHERE i.equipment_id=e.id AND i.status<>'CLOSED'),'')||
                        ':'||(SELECT count(*) FROM pending_equipment_reports p WHERE p.equipment_id=e.id AND p.resolved_incident_id IS NULL) AS stamp
                     FROM equipment e
                    """, rs -> { current.put(rs.getString("code"),rs.getString("stamp")); });
            var changed = current.entrySet().stream().filter(entry -> !entry.getValue().equals(maintenanceStamps.get(entry.getKey())))
                    .map(Map.Entry::getKey).toList();
            maintenanceStamps = Map.copyOf(current);
            if (!changed.isEmpty()) publish("maintenance.changed",Map.of("equipmentCodes",changed));
        } catch (RuntimeException cause) {
            // 保留上次摘要，下次再對帳；不影響設備監控及安全驗證。
            log.debug("維修摘要同步暫時失敗",cause);
        }
    }

    private void send(SseEmitter emitter, String name, Object payload) {
        DatabaseUserDetails principal = clients.get(emitter);
        if (principal == null) return;
        // 長連線不會重新經過登入 Filter，因此每次推送前也核對憑證版號與啟用狀態。
        Integer valid = jdbcTemplate.queryForObject("SELECT count(*) FROM app_users WHERE id=? AND enabled=true AND auth_version=?",
                Integer.class, principal.getUserId(), principal.getAuthVersion());
        if (valid == null || valid != 1) {
            clients.remove(emitter);
            emitter.complete();
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(name).data(payload));
        } catch (IOException | IllegalStateException exception) {
            clients.remove(emitter);
            emitter.completeWithError(exception);
        }
    }
}
