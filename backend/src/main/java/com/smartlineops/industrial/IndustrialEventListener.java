package com.smartlineops.industrial;

import com.smartlineops.monitoring.MonitoringEventHub;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
public class IndustrialEventListener {

    private final MonitoringEventHub eventHub;

    @Async("monitoringEventExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAccepted(IndustrialSnapshotAccepted event) {
        eventHub.publish("equipment.updated", java.util.Map.of("eventId",event.eventId(),"sequence",event.sequence(),"equipmentCodes",event.equipmentCodes()));
        if (!event.alarmChangedCodes().isEmpty()) eventHub.publish("alarm.changed",
                java.util.Map.of("eventId",event.eventId(),"sequence",event.sequence(),"equipmentCodes",event.alarmChangedCodes()));
    }
}
