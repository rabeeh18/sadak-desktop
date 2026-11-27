package com.sadak.desktop.model;

import com.sadak.desktop.core.BusinessException;

import java.time.Duration;
import java.time.Instant;

/** A problem that needs a person: an owner, a timeline and one recommended fix. */
public class Incident {

    public long id;
    public String code;
    public IncidentType type;
    public RiskBand severity;
    public IncidentStatus status = IncidentStatus.DETECTED;
    public Long tripId;
    public Long shipmentId;
    public Long vehicleId;
    public String title;
    public String details;
    public Instant detectedAt;
    public Instant lastDetectedAt;
    public int detectionCount = 1;
    public Instant acknowledgedAt;
    public String ownerUsername;
    public Instant resolvedAt;
    public String resolution;
    public boolean conditionCleared;
    public int version;

    /** Loaded on demand. */
    public String tripCode;
    public String vehicleRegistration;

    /** The condition was seen again; returns true when it got worse. */
    public boolean redetect(RiskBand newSeverity, String newTitle, String newDetails, Instant at) {
        boolean worse = newSeverity.ordinal() > severity.ordinal();
        if (worse || status == IncidentStatus.DETECTED) {
            severity = newSeverity;
        }
        title = newTitle;
        details = newDetails;
        lastDetectedAt = at;
        detectionCount++;
        conditionCleared = false;
        return worse;
    }

    public void acknowledge(String by, Instant at) {
        requireOpen();
        if (status == IncidentStatus.DETECTED) {
            status = IncidentStatus.IN_PROGRESS;
            acknowledgedAt = at;
        }
        ownerUsername = by;
    }

    public void actionTaken(String by, Instant at) {
        requireOpen();
        if (acknowledgedAt == null) {
            acknowledgedAt = at;
        }
        if (ownerUsername == null) {
            ownerUsername = by;
        }
        status = IncidentStatus.IN_PROGRESS;
    }

    public void resolve(String resolution, Instant at) {
        requireOpen();
        status = IncidentStatus.RESOLVED;
        this.resolution = resolution;
        resolvedAt = at;
    }

    private void requireOpen() {
        if (status == IncidentStatus.RESOLVED) {
            throw new BusinessException(code + " is already resolved");
        }
    }

    public Duration openFor(Instant now) {
        return Duration.between(detectedAt, resolvedAt != null ? resolvedAt : now);
    }
}
