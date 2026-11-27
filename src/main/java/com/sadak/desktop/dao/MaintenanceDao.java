package com.sadak.desktop.dao;

import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.MaintenanceRecord;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public class MaintenanceDao {

    private static final String SELECT = """
        SELECT m.id, m.vehicle_id, m.kind, m.reason, m.started_at, m.ended_at, m.created_by, v.registration
        FROM maintenance_records m JOIN vehicles v ON v.id = m.vehicle_id""";

    static MaintenanceRecord map(ResultSet rs) throws SQLException {
        MaintenanceRecord m = new MaintenanceRecord();
        m.id = rs.getLong("id");
        m.vehicleId = rs.getLong("vehicle_id");
        m.kind = Sql.enumOf(MaintenanceRecord.Kind.class, rs, "kind");
        m.reason = rs.getString("reason");
        m.startedAt = Sql.instant(rs, "started_at");
        m.endedAt = Sql.instant(rs, "ended_at");
        m.createdBy = rs.getString("created_by");
        m.registration = rs.getString("registration");
        return m;
    }

    public Optional<MaintenanceRecord> open(long vehicleId) {
        return Sql.one(SELECT + " WHERE m.vehicle_id = ? AND m.ended_at IS NULL", MaintenanceDao::map, vehicleId);
    }

    public List<MaintenanceRecord> forVehicle(long vehicleId) {
        return Sql.list(SELECT + " WHERE m.vehicle_id = ? ORDER BY m.started_at DESC", MaintenanceDao::map, vehicleId);
    }

    public List<MaintenanceRecord> recent(int limit) {
        return Sql.list(SELECT + " ORDER BY m.started_at DESC LIMIT " + limit, MaintenanceDao::map);
    }

    public long insert(MaintenanceRecord m) {
        m.id = Sql.insert("INSERT INTO maintenance_records (vehicle_id, kind, reason, started_at, created_by) VALUES (?, ?, ?, ?, ?)",
            m.vehicleId, m.kind, m.reason, m.startedAt, m.createdBy);
        return m.id;
    }

    public void close(long id, Instant at) {
        Sql.update("UPDATE maintenance_records SET ended_at = ? WHERE id = ?", at, id);
    }
}
