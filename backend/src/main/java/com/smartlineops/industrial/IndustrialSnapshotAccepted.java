package com.smartlineops.industrial;

import java.util.UUID;

public record IndustrialSnapshotAccepted(UUID eventId, long sequence) {
}
