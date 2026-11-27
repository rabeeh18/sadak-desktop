package com.sadak.desktop.dao;

import com.sadak.desktop.core.NotFoundException;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.VehicleStatus;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

public class VehicleDao {

    private static final String SELECT = """
        SELECT v.id, v.registration, v.type, v.capacity_kg, v.home_warehouse_id, v.status, v.last_lat, v.last_lng,
               v.last_seen_at, v.simulated, w.name AS wh_name, w.code AS wh_code, w.lat AS wh_lat, w.lng AS wh_lng
        FROM vehicles v JOIN warehouses w ON w.id = v.home_warehouse_id""";

    static Vehicle map(ResultSet rs) throws SQLException {
        Vehicle v = new Vehicle();
        v.id = rs.getLong("id");
        v.registration = rs.getString("registration");
        v.type = rs.getString("type");
        v.capacityKg = rs.getInt("capacity_kg");
        v.homeWarehouseId = rs.getLong("home_warehouse_id");
        v.status = Sql.enumOf(VehicleStatus.class, rs, "status");
        v.lastLat = Sql.doubleOrNull(rs, "last_lat");
        v.lastLng = Sql.doubleOrNull(rs, "last_lng");
        v.lastSeenAt = Sql.instant(rs, "last_seen_at");
        v.simulated = rs.getBoolean("simulated");
        v.homeWarehouseName = rs.getString("wh_name");
        v.homeWarehouseCode = rs.getString("wh_code");
        v.homeLat = rs.getDouble("wh_lat");
        v.homeLng = rs.getDouble("wh_lng");
        return v;
    }

    public List<Vehicle> all() {
        return Sql.list(SELECT + " ORDER BY v.registration", VehicleDao::map);
    }

    public Optional<Vehicle> find(long id) {
        return Sql.one(SELECT + " WHERE v.id = ?", VehicleDao::map, id);
    }

    public Vehicle get(long id) {
        return find(id).orElseThrow(() -> new NotFoundException("Vehicle", id));
    }

    /** SELECT ... FOR UPDATE: a pessimistic row lock so two dispatchers cannot take the same vehicle. */
    public Vehicle lock(long id) {
        return Sql.one(SELECT + " WHERE v.id = ? FOR UPDATE", VehicleDao::map, id)
            .orElseThrow(() -> new NotFoundException("Vehicle", id));
    }

    public List<Vehicle> byStatus(VehicleStatus status) {
        return Sql.list(SELECT + " WHERE v.status = ? ORDER BY v.registration", VehicleDao::map, status);
    }

    public List<Vehicle> byStatuses(Collection<VehicleStatus> statuses) {
        String in = statuses.stream().map(s -> "'" + s.name() + "'").collect(Collectors.joining(","));
        return Sql.list(SELECT + " WHERE v.status IN (" + in + ") ORDER BY v.registration", VehicleDao::map);
    }

    public boolean registrationExists(String registration) {
        return Sql.count("SELECT COUNT(*) FROM vehicles WHERE registration = ?", registration) > 0;
    }

    public long insert(Vehicle v) {
        v.id = Sql.insert("INSERT INTO vehicles (registration, type, capacity_kg, home_warehouse_id, status, last_lat, last_lng, simulated) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            v.registration, v.type, v.capacityKg, v.homeWarehouseId, v.status, v.lastLat, v.lastLng, v.simulated);
        return v.id;
    }

    public void update(Vehicle v) {
        Sql.update("UPDATE vehicles SET type = ?, capacity_kg = ?, home_warehouse_id = ?, status = ?, simulated = ? WHERE id = ?",
            v.type, v.capacityKg, v.homeWarehouseId, v.status, v.simulated, v.id);
    }

    public void setStatus(long id, VehicleStatus status) {
        Sql.update("UPDATE vehicles SET status = ? WHERE id = ?", status, id);
    }

    public void recordPosition(long id, double lat, double lng, Instant at) {
        Sql.update("UPDATE vehicles SET last_lat = ?, last_lng = ?, last_seen_at = ? WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at <= ?)",
            lat, lng, at, id, at);
    }
}
