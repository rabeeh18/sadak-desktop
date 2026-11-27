package com.sadak.desktop.model;

import java.time.Instant;

/** One line on an incident's timeline. */
public class IncidentAction {

    public enum Kind {
        ACKNOWLEDGED("Picked up"),
        CONTACTED_DRIVER("Contacted driver"),
        NEW_TIME("Gave customers a new time"),
        ADJUSTED_ETA("Adjusted ETA"),
        RECALCULATED_ROUTE("Recalculated route"),
        REASSIGNED("Reassigned vehicle/driver"),
        MARKED_FAILED("Marked delivery failed"),
        ESCALATED("Escalated"),
        NOTE("Note"),
        CONDITION_CLEARED("Condition cleared"),
        RESOLVED("Resolved");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public long id;
    public long incidentId;
    public Kind kind;
    public String note;
    public String actor;
    public Instant performedAt;

    public IncidentAction() {
    }

    public IncidentAction(long incidentId, Kind kind, String note, String actor, Instant performedAt) {
        this.incidentId = incidentId;
        this.kind = kind;
        this.note = note;
        this.actor = actor;
        this.performedAt = performedAt;
    }
}
