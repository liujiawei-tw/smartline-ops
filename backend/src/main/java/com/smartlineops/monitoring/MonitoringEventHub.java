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
