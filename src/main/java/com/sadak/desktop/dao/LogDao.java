package com.sadak.desktop.dao;

import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.RiskBand;

import java.time.Instant;
import java.util.List;

/**
 * The append-only records: status history, audit log, risk evaluations, SLA breaches, location history
 * and notifications.
 */
public class LogDao {

    public static final String TRIP = "TRIP";
    public static final String STOP = "STOP";
    public static final String SHIPMENT = "SHIPMENT";

    public record Change(Instant at, String summary, String actor) {
    }

    public record StatusChange(Instant at, String from, String to, String reason, String actor) {
    }

    public record Notification(long id, RiskBand severity, String title, String body, String link, Instant createdAt, Instant readAt) {
    }

    public record LocationRow(long vehicleId, Long tripId, Instant at, double lat, double lng, float speedKph) {
    }

    public void history(String entityType, long entityId, Object from, Object to, String reason, String actor, Instant at) {
        Sql.insert("INSERT INTO status_history (entity_type, entity_id, from_status, to_status, reason, actor, changed_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
            entityType, entityId, from == null ? null : from.toString(), to.toString(), reason, actor, at);
    }

    public List<StatusChange> historyOf(String entityType, long entityId) {
        return Sql.list("SELECT changed_at, from_status, to_status, reason, actor FROM status_history WHERE entity_type = ? AND entity_id = ? ORDER BY changed_at, id",
            rs -> new StatusChange(Sql.instant(rs, "changed_at"), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)),
            entityType, entityId);
    }

    public void audit(String actor, String action, String entityType, Object entityId, String summary, Instant at) {
        String text = summary.length() > 300 ? summary.substring(0, 297) + "..." : summary;
        Sql.insert("INSERT INTO audit_log (actor, action, entity_type, entity_id, summary, occurred_at) VALUES (?, ?, ?, ?, ?, ?)",
            actor, action, entityType, entityId == null ? null : entityId.toString(), text, at);
    }

    public List<Change> auditOf(String entityType, Object entityId, int limit) {
        return Sql.list("SELECT occurred_at, summary, actor FROM audit_log WHERE entity_type = ? AND entity_id = ? ORDER BY occurred_at DESC LIMIT " + limit,
            rs -> new Change(Sql.instant(rs, "occurred_at"), rs.getString(2), rs.getString(3)), entityType, entityId.toString());
    }

    public void riskEvaluation(long tripId, Instant at, int score, RiskBand band, String reasons) {
        Sql.insert("INSERT INTO risk_evaluations (trip_id, evaluated_at, score, band, reasons) VALUES (?, ?, ?, ?, ?)",
            tripId, at, score, band, reasons);
    }

    public record RiskEval(Instant at, int score, RiskBand band, String reasons) {
    }

    public List<RiskEval> riskHistory(long tripId, int limit) {
        return Sql.list("SELECT evaluated_at, score, band, reasons FROM risk_evaluations WHERE trip_id = ? ORDER BY evaluated_at DESC LIMIT " + limit,
            rs -> new RiskEval(Sql.instant(rs, "evaluated_at"), rs.getInt(2), Sql.enumOf(RiskBand.class, rs, "band"), rs.getString(4)), tripId);
    }

    public boolean breachExists(long shipmentId, String kind) {
        return Sql.count("SELECT COUNT(*) FROM sla_breach_events WHERE shipment_id = ? AND kind = ?", shipmentId, kind) > 0;
    }

    /** INSERT IGNORE: the unique (shipment, kind) key makes a second report of the same breach a no-op. */
    public void breach(long shipmentId, Long tripId, Instant deadline, Instant breachedAt, int minutesLate, String kind) {
        Sql.update("INSERT IGNORE INTO sla_breach_events (shipment_id, trip_id, deadline, breached_at, minutes_late, kind) VALUES (?, ?, ?, ?, ?, ?)",
            shipmentId, tripId, deadline, breachedAt, minutesLate, kind);
    }

    public void locations(List<LocationRow> rows) {
        Sql.batch("INSERT INTO vehicle_locations (vehicle_id, trip_id, recorded_at, lat, lng, speed_kph) VALUES (?, ?, ?, ?, ?, ?)",
            rows.stream().map(r -> new Object[] {r.vehicleId(), r.tripId(), r.at(), r.lat(), r.lng(), r.speedKph()}).toList());
    }

    public List<double[]> trail(long tripId) {
        return Sql.list("SELECT lat, lng FROM vehicle_locations WHERE trip_id = ? ORDER BY recorded_at",
            rs -> new double[] {rs.getDouble(1), rs.getDouble(2)}, tripId);
    }

    public int deleteLocationsBefore(Instant cutoff) {
        return Sql.update("DELETE FROM vehicle_locations WHERE recorded_at < ?", cutoff);
    }

    public void notify(long userId, RiskBand severity, String title, String body, String link, Instant at) {
        Sql.insert("INSERT INTO notifications (user_id, severity, title, body, link, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            userId, severity, title, body, link, at);
    }

    public List<Notification> notifications(long userId, int limit) {
        return Sql.list("SELECT id, severity, title, body, link, created_at, read_at FROM notifications WHERE user_id = ? ORDER BY created_at DESC LIMIT " + limit,
            rs -> new Notification(rs.getLong(1), Sql.enumOf(RiskBand.class, rs, "severity"), rs.getString(3), rs.getString(4),
                rs.getString(5), Sql.instant(rs, "created_at"), Sql.instant(rs, "read_at")), userId);
    }

    public long unread(long userId) {
        return Sql.count("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND read_at IS NULL", userId);
    }

    public void markAllRead(long userId, Instant at) {
        Sql.update("UPDATE notifications SET read_at = ? WHERE user_id = ? AND read_at IS NULL", at, userId);
    }
}
