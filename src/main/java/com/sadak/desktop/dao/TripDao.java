package com.sadak.desktop.dao;

import com.sadak.desktop.core.NotFoundException;
import com.sadak.desktop.db.DataException;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.RiskBand;
import com.sadak.desktop.model.RouteVersion;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** Trips with their stops, route versions, assignments and delivery proofs. */
public class TripDao {

    private static final String SELECT = """
        SELECT id, code, warehouse_id, vehicle_id, driver_id, status, planned_start, planned_end, actual_start, actual_end,
               total_weight_kg, delay_adjust_min, auto_complete_stops, risk_score, risk_band, risk_reasons, risk_evaluated_at,
               created_by, created_at, version
        FROM trips""";

    private static final String SELECT_STOP = """
        SELECT id, trip_id, seq, kind, name, address, lat, lng, service_min, planned_arrival, eta, actual_arrival,
               actual_departure, status, route_version_no, leg_index
        FROM trip_stops""";

    private final WarehouseDao warehouses;
    private final VehicleDao vehicles;
    private final DriverDao drivers;

    public TripDao(WarehouseDao warehouses, VehicleDao vehicles, DriverDao drivers) {
        this.warehouses = warehouses;
        this.vehicles = vehicles;
        this.drivers = drivers;
    }

    static Trip map(ResultSet rs) throws SQLException {
        Trip t = new Trip();
        t.id = rs.getLong("id");
        t.code = rs.getString("code");
        t.warehouseId = rs.getLong("warehouse_id");
        t.vehicleId = rs.getLong("vehicle_id");
        t.driverId = rs.getLong("driver_id");
        t.status = Sql.enumOf(TripStatus.class, rs, "status");
        t.plannedStart = Sql.instant(rs, "planned_start");
        t.plannedEnd = Sql.instant(rs, "planned_end");
        t.actualStart = Sql.instant(rs, "actual_start");
        t.actualEnd = Sql.instant(rs, "actual_end");
        t.totalWeightKg = rs.getInt("total_weight_kg");
        t.delayAdjustMin = rs.getInt("delay_adjust_min");
        t.autoCompleteStops = rs.getBoolean("auto_complete_stops");
        t.riskScore = rs.getInt("risk_score");
        t.riskBand = Sql.enumOf(RiskBand.class, rs, "risk_band");
        t.riskReasons = rs.getString("risk_reasons");
        t.riskEvaluatedAt = Sql.instant(rs, "risk_evaluated_at");
        t.createdBy = rs.getString("created_by");
        t.createdAt = Sql.instant(rs, "created_at");
        t.version = rs.getInt("version");
        return t;
    }

    static TripStop mapStop(ResultSet rs) throws SQLException {
        TripStop s = new TripStop();
        s.id = rs.getLong("id");
        s.tripId = rs.getLong("trip_id");
        s.seq = rs.getInt("seq");
        s.kind = Sql.enumOf(TripStop.Kind.class, rs, "kind");
        s.name = rs.getString("name");
        s.address = rs.getString("address");
        s.lat = rs.getDouble("lat");
        s.lng = rs.getDouble("lng");
        s.serviceMin = rs.getInt("service_min");
        s.plannedArrival = Sql.instant(rs, "planned_arrival");
        s.eta = Sql.instant(rs, "eta");
        s.actualArrival = Sql.instant(rs, "actual_arrival");
        s.actualDeparture = Sql.instant(rs, "actual_departure");
        s.status = Sql.enumOf(StopStatus.class, rs, "status");
        s.routeVersionNo = rs.getInt("route_version_no");
        s.legIndex = rs.getInt("leg_index");
        return s;
    }

    // ---------------------------------------------------------------- trips

    public Optional<Trip> find(long id) {
        return Sql.one(SELECT + " WHERE id = ?", TripDao::map, id).map(this::withStops);
    }

    /** The trip with its stops, warehouse, vehicle and driver. */
    public Trip get(long id) {
        return find(id).map(this::withResources).orElseThrow(() -> new NotFoundException("Trip", id));
    }

    /** Locks the trip row (SELECT ... FOR UPDATE) for the rest of the transaction. */
    public Trip lock(long id) {
        Trip t = Sql.one(SELECT + " WHERE id = ? FOR UPDATE", TripDao::map, id)
            .orElseThrow(() -> new NotFoundException("Trip", id));
        return withResources(withStops(t));
    }

    public List<Trip> byStatuses(Collection<TripStatus> statuses) {
        String in = statuses.stream().map(s -> "'" + s.name() + "'").collect(Collectors.joining(","));
        List<Trip> trips = Sql.list(SELECT + " WHERE status IN (" + in + ") ORDER BY planned_start", TripDao::map);
        trips.forEach(t -> withResources(withStops(t)));
        return trips;
    }

    /** Recent trips for the trips list, newest first, without stops loaded. */
    public List<Trip> recent(Instant since, TripStatus status, Long warehouseId, int limit) {
        StringBuilder sql = new StringBuilder(SELECT + " WHERE planned_start >= ?");
        List<Object> params = new java.util.ArrayList<>(List.of(since));
        if (status != null) {
            sql.append(" AND status = ?");
            params.add(status);
        }
        if (warehouseId != null) {
            sql.append(" AND warehouse_id = ?");
            params.add(warehouseId);
        }
        sql.append(" ORDER BY planned_start DESC LIMIT ").append(limit);
        return Sql.list(sql.toString(), TripDao::map, params.toArray());
    }

    public List<Trip> forVehicle(long vehicleId, int limit) {
        return Sql.list(SELECT + " WHERE vehicle_id = ? ORDER BY planned_start DESC LIMIT " + limit, TripDao::map, vehicleId);
    }

    public List<Trip> forDriver(long driverId, int limit) {
        return Sql.list(SELECT + " WHERE driver_id = ? ORDER BY planned_start DESC LIMIT " + limit, TripDao::map, driverId);
    }

    public Optional<Trip> liveForVehicle(long vehicleId) {
        return Sql.one(SELECT + " WHERE vehicle_id = ? AND status IN ('PLANNED', 'IN_PROGRESS')", TripDao::map, vehicleId);
    }

    public Optional<Trip> liveForDriver(long driverId) {
        return Sql.one(SELECT + " WHERE driver_id = ? AND status IN ('PLANNED', 'IN_PROGRESS') ORDER BY planned_start LIMIT 1",
            TripDao::map, driverId).map(this::withStops).map(this::withResources);
    }

    public Map<Long, Long> stopCounts(Collection<Long> tripIds) {
        if (tripIds.isEmpty()) {
            return Map.of();
        }
        String in = tripIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        return Sql.list("SELECT trip_id, COUNT(*) AS n FROM trip_stops WHERE trip_id IN (" + in + ") GROUP BY trip_id",
            rs -> Map.entry(rs.getLong(1), rs.getLong(2))).stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public Trip withStops(Trip t) {
        t.stops = Sql.list(SELECT_STOP + " WHERE trip_id = ? ORDER BY seq", TripDao::mapStop, t.id);
        return t;
    }

    /** Only the warehouse (one query), for the monitoring loop which needs its name and city. */
    public Trip withWarehouse(Trip t) {
        t.warehouse = warehouses.get(t.warehouseId);
        return t;
    }

    public Trip withResources(Trip t) {
        t.warehouse = warehouses.get(t.warehouseId);
        t.vehicle = vehicles.get(t.vehicleId);
        t.driver = drivers.get(t.driverId);
        return t;
    }

    public String nextCode() {
        return "TR-" + Sql.nextValue("trip");
    }

    public long insert(Trip t) {
        t.id = Sql.insert("""
            INSERT INTO trips (code, warehouse_id, vehicle_id, driver_id, status, planned_start, planned_end, total_weight_kg,
                               auto_complete_stops, created_by, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            t.code, t.warehouseId, t.vehicleId, t.driverId, t.status, t.plannedStart, t.plannedEnd, t.totalWeightKg,
            t.autoCompleteStops, t.createdBy, t.createdAt);
        return t.id;
    }

    /**
     * Writes the trip back with an optimistic lock: the update only applies if nobody changed the row since it
     * was read (same {@code version}); otherwise the transaction is retried.
     */
    public void update(Trip t) {
        int rows = Sql.update("""
            UPDATE trips SET vehicle_id = ?, driver_id = ?, status = ?, planned_start = ?, planned_end = ?, actual_start = ?,
                   actual_end = ?, total_weight_kg = ?, delay_adjust_min = ?, auto_complete_stops = ?, risk_score = ?,
                   risk_band = ?, risk_reasons = ?, risk_evaluated_at = ?, version = version + 1
            WHERE id = ? AND version = ?""",
            t.vehicleId, t.driverId, t.status, t.plannedStart, t.plannedEnd, t.actualStart, t.actualEnd, t.totalWeightKg,
            t.delayAdjustMin, t.autoCompleteStops, t.riskScore, t.riskBand, t.riskReasons, t.riskEvaluatedAt, t.id, t.version);
        if (rows == 0) {
            throw DataException.optimisticLock("Trip " + t.code);
        }
        t.version++;
    }

    /** Risk results only: written by monitoring without touching the version, so it never collides with a dispatcher. */
    public void updateRisk(long tripId, int score, RiskBand band, String reasons, Instant at) {
        Sql.update("UPDATE trips SET risk_score = ?, risk_band = ?, risk_reasons = ?, risk_evaluated_at = ? WHERE id = ?",
            score, band, reasons, at, tripId);
    }

    // ---------------------------------------------------------------- stops

    public long insertStop(TripStop s) {
        s.id = Sql.insert("""
            INSERT INTO trip_stops (trip_id, seq, kind, name, address, lat, lng, service_min, planned_arrival, eta,
                                    actual_arrival, actual_departure, status, route_version_no, leg_index)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            s.tripId, s.seq, s.kind, s.name, s.address, s.lat, s.lng, s.serviceMin, s.plannedArrival, s.eta,
            s.actualArrival, s.actualDeparture, s.status, s.routeVersionNo, s.legIndex);
        return s.id;
    }

    public void updateStop(TripStop s) {
        Sql.update("""
            UPDATE trip_stops SET seq = ?, planned_arrival = ?, eta = ?, actual_arrival = ?, actual_departure = ?, status = ?,
                   route_version_no = ?, leg_index = ?
            WHERE id = ?""",
            s.seq, s.plannedArrival, s.eta, s.actualArrival, s.actualDeparture, s.status, s.routeVersionNo, s.legIndex, s.id);
    }

    public void updateEta(long stopId, Instant eta) {
        Sql.update("UPDATE trip_stops SET eta = ? WHERE id = ?", eta, stopId);
    }

    public Optional<TripStop> findStop(long stopId) {
        return Sql.one(SELECT_STOP + " WHERE id = ?", TripDao::mapStop, stopId);
    }

    // ---------------------------------------------------------------- routes

    static RouteVersion mapRoute(ResultSet rs) throws SQLException {
        RouteVersion r = new RouteVersion();
        r.id = rs.getLong("id");
        r.tripId = rs.getLong("trip_id");
        r.versionNo = rs.getInt("version_no");
        r.active = rs.getBoolean("active");
        r.geometry = rs.getString("geometry");
        r.distanceM = rs.getInt("distance_m");
        r.durationS = rs.getInt("duration_s");
        r.legDistancesM = rs.getString("leg_distances_m");
        r.legDurationsS = rs.getString("leg_durations_s");
        r.estimated = rs.getBoolean("estimated");
        r.reason = rs.getString("reason");
        r.createdBy = rs.getString("created_by");
        r.createdAt = Sql.instant(rs, "created_at");
        return r;
    }

    private static final String SELECT_ROUTE = """
        SELECT id, trip_id, version_no, active, geometry, distance_m, duration_s, leg_distances_m, leg_durations_s,
               estimated, reason, created_by, created_at
        FROM route_versions""";

    public Optional<RouteVersion> activeRoute(long tripId) {
        return Sql.one(SELECT_ROUTE + " WHERE trip_id = ? AND active", TripDao::mapRoute, tripId);
    }

    public List<RouteVersion> routes(long tripId) {
        return Sql.list(SELECT_ROUTE + " WHERE trip_id = ? ORDER BY version_no", TripDao::mapRoute, tripId);
    }

    public long insertRoute(RouteVersion r) {
        r.id = Sql.insert("""
            INSERT INTO route_versions (trip_id, version_no, active, geometry, distance_m, duration_s, leg_distances_m,
                                        leg_durations_s, estimated, reason, created_by, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            r.tripId, r.versionNo, r.active, r.geometry, r.distanceM, r.durationS, r.legDistancesM, r.legDurationsS,
            r.estimated, r.reason, r.createdBy, r.createdAt);
        return r.id;
    }

    public void deactivateRoute(long routeId) {
        Sql.update("UPDATE route_versions SET active = FALSE WHERE id = ?", routeId);
    }

    // ---------------------------------------------------------------- assignments and proofs

    public void insertAssignment(long tripId, long vehicleId, long driverId, String reason, String by, Instant at) {
        Sql.insert("INSERT INTO trip_assignments (trip_id, vehicle_id, driver_id, reason, assigned_by, assigned_at) VALUES (?, ?, ?, ?, ?, ?)",
            tripId, vehicleId, driverId, reason, by, at);
    }

    public record Assignment(Instant at, String registration, String driver, String reason, String by) {
    }

    public List<Assignment> assignments(long tripId) {
        return Sql.list("""
            SELECT a.assigned_at, v.registration, d.full_name, a.reason, a.assigned_by
            FROM trip_assignments a JOIN vehicles v ON v.id = a.vehicle_id JOIN drivers d ON d.id = a.driver_id
            WHERE a.trip_id = ? ORDER BY a.assigned_at, a.id""",
            rs -> new Assignment(Sql.instant(rs, "assigned_at"), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)),
            tripId);
    }

    public void insertProof(long stopId, String recipient, String note, Double lat, Double lng, String by, Instant at) {
        Sql.insert("INSERT INTO delivery_proofs (stop_id, recipient_name, note, lat, lng, captured_by, captured_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
            stopId, recipient, note, lat, lng, by, at);
    }

    public record Proof(long stopId, String recipient, String note, Instant at) {
    }

    public Map<Long, Proof> proofs(long tripId) {
        return Sql.list("""
            SELECT p.stop_id, p.recipient_name, p.note, p.captured_at FROM delivery_proofs p
            JOIN trip_stops s ON s.id = p.stop_id WHERE s.trip_id = ?""",
            rs -> new Proof(rs.getLong(1), rs.getString(2), rs.getString(3), Sql.instant(rs, "captured_at")), tripId)
            .stream().collect(Collectors.toMap(Proof::stopId, p -> p, (a, b) -> b));
    }
}
