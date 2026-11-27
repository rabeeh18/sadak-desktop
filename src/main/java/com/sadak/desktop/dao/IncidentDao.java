package com.sadak.desktop.dao;

import com.sadak.desktop.core.NotFoundException;
import com.sadak.desktop.db.DataException;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Incident;
import com.sadak.desktop.model.IncidentAction;
import com.sadak.desktop.model.IncidentStatus;
import com.sadak.desktop.model.IncidentType;
import com.sadak.desktop.model.RiskBand;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class IncidentDao {

    private static final String SELECT = """
        SELECT i.id, i.code, i.type, i.severity, i.status, i.trip_id, i.shipment_id, i.vehicle_id, i.title, i.details,
               i.detected_at, i.last_detected_at, i.detection_count, i.acknowledged_at, i.owner_username, i.resolved_at,
               i.resolution, i.condition_cleared, i.version, t.code AS trip_code, v.registration AS reg
        FROM incidents i LEFT JOIN trips t ON t.id = i.trip_id LEFT JOIN vehicles v ON v.id = i.vehicle_id""";

    static Incident map(ResultSet rs) throws SQLException {
        Incident i = new Incident();
        i.id = rs.getLong("id");
        i.code = rs.getString("code");
        i.type = Sql.enumOf(IncidentType.class, rs, "type");
        i.severity = Sql.enumOf(RiskBand.class, rs, "severity");
        i.status = Sql.enumOf(IncidentStatus.class, rs, "status");
        i.tripId = Sql.longOrNull(rs, "trip_id");
        i.shipmentId = Sql.longOrNull(rs, "shipment_id");
        i.vehicleId = Sql.longOrNull(rs, "vehicle_id");
        i.title = rs.getString("title");
        i.details = rs.getString("details");
        i.detectedAt = Sql.instant(rs, "detected_at");
        i.lastDetectedAt = Sql.instant(rs, "last_detected_at");
        i.detectionCount = rs.getInt("detection_count");
        i.acknowledgedAt = Sql.instant(rs, "acknowledged_at");
        i.ownerUsername = rs.getString("owner_username");
        i.resolvedAt = Sql.instant(rs, "resolved_at");
        i.resolution = rs.getString("resolution");
        i.conditionCleared = rs.getBoolean("condition_cleared");
        i.version = rs.getInt("version");
        i.tripCode = rs.getString("trip_code");
        i.vehicleRegistration = rs.getString("reg");
        return i;
    }

    public Optional<Incident> find(long id) {
        return Sql.one(SELECT + " WHERE i.id = ?", IncidentDao::map, id);
    }

    public Incident get(long id) {
        return find(id).orElseThrow(() -> new NotFoundException("Incident", id));
    }

    public Optional<Incident> findOpen(long tripId, IncidentType type) {
        return Sql.one(SELECT + " WHERE i.trip_id = ? AND i.type = ? AND i.status <> 'RESOLVED'", IncidentDao::map, tripId, type);
    }

    public List<Incident> openForTrip(long tripId) {
        return Sql.list(SELECT + " WHERE i.trip_id = ? AND i.status <> 'RESOLVED' ORDER BY i.detected_at", IncidentDao::map, tripId);
    }

    public List<Incident> forTrip(long tripId) {
        return Sql.list(SELECT + " WHERE i.trip_id = ? ORDER BY i.detected_at DESC", IncidentDao::map, tripId);
    }

    /** Open incidents, the worst and oldest first. */
    public List<Incident> openBySeverity() {
        return Sql.list(SELECT + " WHERE i.status <> 'RESOLVED' ORDER BY FIELD(i.severity, 'HIGH', 'MEDIUM', 'LOW'), FIELD(i.status, 'DETECTED', 'IN_PROGRESS'), i.detected_at",
            IncidentDao::map);
    }

    public List<Incident> recentlyClosed(int limit) {
        return Sql.list(SELECT + " WHERE i.status = 'RESOLVED' ORDER BY i.resolved_at DESC LIMIT " + limit, IncidentDao::map);
    }

    public List<Incident> history(IncidentType type, int limit) {
        List<Object> params = new ArrayList<>();
        String where = " WHERE 1 = 1";
        if (type != null) {
            where += " AND i.type = ?";
            params.add(type);
        }
        return Sql.list(SELECT + where + " ORDER BY i.detected_at DESC LIMIT " + limit, IncidentDao::map, params.toArray());
    }

    public long countOpen() {
        return Sql.count("SELECT COUNT(*) FROM incidents WHERE status <> 'RESOLVED'");
    }

    public String nextCode() {
        return "INC-" + Sql.nextValue("incident");
    }

    /** Fails with a duplicate key when another thread opened the same incident first (ux_incident_open). */
    public long insert(Incident i) {
        i.id = Sql.insert("""
            INSERT INTO incidents (code, type, severity, status, trip_id, shipment_id, vehicle_id, title, details, detected_at,
                                   last_detected_at, detection_count)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            i.code, i.type, i.severity, i.status, i.tripId, i.shipmentId, i.vehicleId, i.title, i.details, i.detectedAt,
            i.lastDetectedAt, i.detectionCount);
        return i.id;
    }

    /** Optimistic lock on {@code version}, like trips. */
    public void update(Incident i) {
        int rows = Sql.update("""
            UPDATE incidents SET severity = ?, status = ?, title = ?, details = ?, last_detected_at = ?, detection_count = ?,
                   acknowledged_at = ?, owner_username = ?, resolved_at = ?, resolution = ?, condition_cleared = ?,
                   version = version + 1
            WHERE id = ? AND version = ?""",
            i.severity, i.status, i.title, i.details, i.lastDetectedAt, i.detectionCount, i.acknowledgedAt, i.ownerUsername,
            i.resolvedAt, i.resolution, i.conditionCleared, i.id, i.version);
        if (rows == 0) {
            throw DataException.optimisticLock("Incident " + i.code);
        }
        i.version++;
    }

    // ---------------------------------------------------------------- timeline

    public void insertAction(IncidentAction a) {
        a.id = Sql.insert("INSERT INTO incident_actions (incident_id, action, note, actor, performed_at) VALUES (?, ?, ?, ?, ?)",
            a.incidentId, a.kind, a.note, a.actor, a.performedAt);
    }

    public List<IncidentAction> actions(long incidentId) {
        return Sql.list("SELECT id, incident_id, action, note, actor, performed_at FROM incident_actions WHERE incident_id = ? ORDER BY performed_at, id",
            rs -> {
                IncidentAction a = new IncidentAction();
                a.id = rs.getLong("id");
                a.incidentId = rs.getLong("incident_id");
                a.kind = Sql.enumOf(IncidentAction.Kind.class, rs, "action");
                a.note = rs.getString("note");
                a.actor = rs.getString("actor");
                a.performedAt = Sql.instant(rs, "performed_at");
                return a;
            }, incidentId);
    }
}
