package com.smartlineops.monitoring;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Slf4j
@Component
public class MonitoringEventHub {

    private final Set<SseEmitter> clients = ConcurrentHashMap.newKeySet();

    public SseEmitter subscribe(Object snapshot) {
        SseEmitter emitter = new SseEmitter(0L);
        clients.add(emitter);
        emitter.onCompletion(() -> clients.remove(emitter));
        emitter.onTimeout(() -> clients.remove(emitter));
        emitter.onError(error -> clients.remove(emitter));
        send(emitter, "snapshot", snapshot);
        return emitter;
    }

    public void publish(String name, Object payload) {
        for (SseEmitter client : clients) {
            send(client, name, payload);
        }
    }

    @Scheduled(fixedDelayString = "#{@smartLineOpsProperties.monitoring.sseHeartbeatSeconds * 1000}")
    public void heartbeat() {
        for (SseEmitter client : clients) {
            send(client, "heartbeat", Map.of("observedAt", Instant.now()));
        }
    }

    private void send(SseEmitter emitter, String name, Object payload) {
        try {
            emitter.send(SseEmitter.event().name(name).data(payload));
        } catch (IOException | IllegalStateException exception) {
            clients.remove(emitter);
            emitter.completeWithError(exception);
        }
    }
}
