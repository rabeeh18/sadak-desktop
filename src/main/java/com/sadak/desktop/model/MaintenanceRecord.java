package com.sadak.desktop.model;

import java.time.Duration;
import java.time.Instant;

/** A workshop visit: a breakdown or a scheduled service. */
public class MaintenanceRecord {

    public enum Kind { BREAKDOWN, SCHEDULED }

    public long id;
    public long vehicleId;
    public String registration;
    public Kind kind;
    public String reason;
    public Instant startedAt;
    public Instant endedAt;
    public String createdBy;

    public boolean isOpen() {
        return endedAt == null;
    }

    public Duration durationUntil(Instant now) {
        return Duration.between(startedAt, endedAt != null ? endedAt : now);
    }
}
