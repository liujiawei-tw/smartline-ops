package com.smartlineops.industrial;

import java.util.UUID;
import java.util.List;

public record IndustrialSnapshotAccepted(UUID eventId, long sequence, List<String> equipmentCodes, List<String> alarmChangedCodes) {
    public IndustrialSnapshotAccepted(UUID eventId,long sequence) { this(eventId,sequence,List.of(),List.of()); }
}
