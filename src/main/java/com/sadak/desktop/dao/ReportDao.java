package com.sadak.desktop.dao;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.db.Sql;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Report queries in plain SQL: the control tower's figures and the analytics screen.
 * Times are stored in UTC; days are counted in India time (UTC+05:30).
 */
public class ReportDao {

    public static final int OPERATING_HOURS_PER_DAY = 12;
    private static final String IST = "'+05:30'";

    public record Filter(LocalDate from, LocalDate to, Long warehouseId, Long vehicleId, Long driverId) {
    }

    // ---------------------------------------------------------------- control tower

    public Map<String, Object> kpis(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, Fmt.ZONE);
        Instant from = today.atStartOfDay(Fmt.ZONE).toInstant();
        Instant to = today.plusDays(1).atStartOfDay(Fmt.ZONE).toInstant();
        Map<String, Object> out = new LinkedHashMap<>();
        out.putAll(Sql.map("""
            SELECT COALESCE(SUM(status = 'IN_PROGRESS'), 0) AS activeTrips, COALESCE(SUM(status = 'PLANNED'), 0) AS plannedTrips
            FROM trips WHERE status IN ('IN_PROGRESS', 'PLANNED')"""));
        out.putAll(Sql.map("""
            SELECT COALESCE(SUM(status = 'DELIVERED'), 0) AS delivered,
                   COALESCE(SUM(status = 'FAILED'), 0) AS failed,
                   COALESCE(SUM(status = 'DELIVERED' AND delivered_at <= deadline), 0) AS onTime,
                   COALESCE(AVG(CASE WHEN status = 'DELIVERED' AND delivered_at > deadline
                                     THEN TIMESTAMPDIFF(SECOND, deadline, delivered_at) / 60 END), 0) AS avgLate
            FROM shipments
            WHERE (delivered_at >= ? AND delivered_at < ?)
               OR (status = 'FAILED' AND stop_id IN (SELECT id FROM trip_stops WHERE actual_departure >= ? AND actual_departure < ?))""",
            from, to, from, to));
        out.putAll(Sql.map("""
            SELECT COALESCE(SUM(status = 'AVAILABLE'), 0) AS idleVehicles,
                   COALESCE(SUM(status IN ('BROKEN_DOWN', 'MAINTENANCE')), 0) AS unavailableVehicles,
                   COALESCE(SUM(status <> 'RETIRED'), 0) AS vehiclesInService
            FROM vehicles"""));
        out.putAll(Sql.map("""
            SELECT COUNT(*) AS openIncidents, COALESCE(SUM(status = 'DETECTED'), 0) AS unhandledIncidents
            FROM incidents WHERE status <> 'RESOLVED'"""));
        return out;
    }

    // ---------------------------------------------------------------- analytics

    private static final String TRIPS = """
        SELECT t.* FROM trips t
        WHERE t.planned_start >= ? AND t.planned_start < ?
          AND t.status IN ('COMPLETED', 'IN_PROGRESS')
          AND (? IS NULL OR t.warehouse_id = ?)
          AND (? IS NULL OR t.vehicle_id = ?)
          AND (? IS NULL OR t.driver_id = ?)""";

    private static Object[] params(Filter f, Object... extra) {
        List<Object> p = new ArrayList<>();
        p.add(f.from().atStartOfDay(Fmt.ZONE).toInstant());
        p.add(f.to().plusDays(1).atStartOfDay(Fmt.ZONE).toInstant());
        p.add(f.warehouseId());
        p.add(f.warehouseId());
        p.add(f.vehicleId());
        p.add(f.vehicleId());
        p.add(f.driverId());
        p.add(f.driverId());
        p.addAll(List.of(extra));
        return p.toArray();
    }

    public Map<String, Object> summary(Filter f, Instant now) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.putAll(Sql.map("WITH ft AS (" + TRIPS + """
            )
            SELECT COUNT(*) AS trips, COALESCE(SUM(status = 'COMPLETED'), 0) AS completed,
                   COALESCE(AVG(CASE WHEN status = 'COMPLETED'
                       THEN TIMESTAMPDIFF(SECOND, actual_start, actual_end) / NULLIF(TIMESTAMPDIFF(SECOND, planned_start, planned_end), 0) END), 1) AS efficiency,
                   COALESCE(SUM(TIMESTAMPDIFF(SECOND, actual_start, COALESCE(actual_end, ?))) / 3600, 0) AS trip_hours
            FROM ft""", params(f, now)));
        out.putAll(Sql.map("WITH ft AS (" + TRIPS + """
            )
            SELECT COALESCE(SUM(s.status = 'DELIVERED'), 0) AS delivered,
                   COALESCE(SUM(s.status = 'FAILED'), 0) AS failed,
                   COALESCE(SUM(s.status = 'DELIVERED' AND s.delivered_at <= s.deadline), 0) AS on_time,
                   COALESCE(AVG(CASE WHEN s.status = 'DELIVERED' AND s.delivered_at > s.deadline
                       THEN TIMESTAMPDIFF(SECOND, s.deadline, s.delivered_at) / 60 END), 0) AS avg_late_min
            FROM shipments s JOIN ft ON ft.id = s.trip_id""", params(f)));
        out.putAll(Sql.map("WITH ft AS (" + TRIPS + ") SELECT COUNT(*) AS breaches FROM sla_breach_events b JOIN ft ON ft.id = b.trip_id", params(f)));
        out.putAll(Sql.map("WITH ft AS (" + TRIPS + """
            )
            SELECT COALESCE(SUM(st.status = 'COMPLETED'), 0) AS stops_done,
                   COALESCE(SUM(st.status IN ('COMPLETED', 'FAILED', 'SKIPPED')), 0) AS stops_closed
            FROM trip_stops st JOIN ft ON ft.id = st.trip_id WHERE st.kind = 'DELIVERY'""", params(f)));
        out.putAll(Sql.map("WITH ft AS (" + TRIPS + """
            )
            SELECT COUNT(*) AS incidents,
                   COALESCE(AVG(CASE WHEN i.resolved_at IS NOT NULL THEN TIMESTAMPDIFF(SECOND, i.detected_at, i.resolved_at) / 60 END), 0) AS resolve_min
            FROM incidents i JOIN ft ON ft.id = i.trip_id""", params(f)));
        Instant from = f.from().atStartOfDay(Fmt.ZONE).toInstant();
        Instant to = f.to().plusDays(1).atStartOfDay(Fmt.ZONE).toInstant();
        out.putAll(Sql.map("""
            SELECT COALESCE(SUM(TIMESTAMPDIFF(SECOND, GREATEST(m.started_at, ?), LEAST(COALESCE(m.ended_at, ?), ?))) / 3600, 0) AS downtime_hours
            FROM maintenance_records m JOIN vehicles v ON v.id = m.vehicle_id
            WHERE m.started_at < ? AND COALESCE(m.ended_at, ?) > ?
              AND (? IS NULL OR v.home_warehouse_id = ?)
              AND (? IS NULL OR v.id = ?)""",
            from, to, to, to, to, from, f.warehouseId(), f.warehouseId(), f.vehicleId(), f.vehicleId()));
        long vehiclesInScope = Sql.count("""
            SELECT COUNT(*) FROM vehicles v WHERE v.status <> 'RETIRED'
              AND (? IS NULL OR v.home_warehouse_id = ?) AND (? IS NULL OR v.id = ?)""",
            f.warehouseId(), f.warehouseId(), f.vehicleId(), f.vehicleId());
        long days = f.to().toEpochDay() - f.from().toEpochDay() + 1;
        double delivered = Sql.num(out.get("delivered"));
        double failed = Sql.num(out.get("failed"));
        double onTime = Sql.num(out.get("on_time"));
        double available = (double) vehiclesInScope * days * OPERATING_HOURS_PER_DAY;
        out.put("on_time_rate", delivered + failed == 0 ? null : 100.0 * onTime / (delivered + failed));
        out.put("utilisation", available == 0 ? null : 100.0 * Sql.num(out.get("trip_hours")) / available);
        double closed = Sql.num(out.get("stops_closed"));
        out.put("stop_completion", closed == 0 ? null : 100.0 * Sql.num(out.get("stops_done")) / closed);
        out.put("vehicles", vehiclesInScope);
        out.put("days", days);
        return out;
    }

    public List<Map<String, Object>> daily(Filter f) {
        return Sql.maps("WITH ft AS (" + TRIPS + ")\n" + """
            SELECT DATE_FORMAT(CONVERT_TZ(ft.planned_start, '+00:00', """ + IST + """
            ), '%Y-%m-%d') AS day,
                   COUNT(DISTINCT ft.id) AS trips,
                   COALESCE(SUM(s.status = 'DELIVERED'), 0) AS delivered,
                   COALESCE(SUM(s.status = 'DELIVERED' AND s.delivered_at <= s.deadline), 0) AS on_time,
                   COALESCE(SUM(s.status = 'FAILED' OR (s.status = 'DELIVERED' AND s.delivered_at > s.deadline)), 0) AS late_or_failed,
                   COALESCE(ROUND(AVG(CASE WHEN s.delivered_at > s.deadline THEN TIMESTAMPDIFF(SECOND, s.deadline, s.delivered_at) / 60 END)), 0) AS avg_late
            FROM ft LEFT JOIN shipments s ON s.trip_id = ft.id
            GROUP BY day ORDER BY day""", params(f));
    }

    public List<Map<String, Object>> byWarehouse(Filter f) {
        return Sql.maps("WITH ft AS (" + TRIPS + """
            )
            SELECT w.id, w.code, w.name, COUNT(DISTINCT ft.id) AS trips,
                   COALESCE(SUM(s.status = 'DELIVERED'), 0) AS delivered,
                   ROUND(100.0 * SUM(s.status = 'DELIVERED' AND s.delivered_at <= s.deadline)
                         / NULLIF(SUM(s.status IN ('DELIVERED', 'FAILED')), 0), 1) AS on_time_rate,
                   COALESCE(ROUND(AVG(CASE WHEN s.delivered_at > s.deadline THEN TIMESTAMPDIFF(SECOND, s.deadline, s.delivered_at) / 60 END)), 0) AS avg_late,
                   (SELECT ROUND(AVG(TIMESTAMPDIFF(SECOND, f2.actual_start, f2.actual_end) / NULLIF(TIMESTAMPDIFF(SECOND, f2.planned_start, f2.planned_end), 0)), 3)
                      FROM ft f2 WHERE f2.warehouse_id = w.id) AS efficiency
            FROM ft JOIN warehouses w ON w.id = ft.warehouse_id LEFT JOIN shipments s ON s.trip_id = ft.id
            GROUP BY w.id, w.code, w.name ORDER BY on_time_rate IS NULL, on_time_rate""", params(f));
    }

    public List<Map<String, Object>> byTown(Filter f) {
        return Sql.maps("WITH ft AS (" + TRIPS + """
            )
            SELECT SUBSTRING_INDEX(st.name, ' — ', 1) AS town, COUNT(*) AS stops,
                   ROUND(AVG(TIMESTAMPDIFF(SECOND, st.planned_arrival, st.actual_arrival) / 60)) AS avg_arrival_delay,
                   ROUND(100.0 * SUM(st.actual_arrival <= st.planned_arrival + INTERVAL 15 MINUTE) / COUNT(*), 1) AS within_15
            FROM trip_stops st JOIN ft ON ft.id = st.trip_id
            WHERE st.kind = 'DELIVERY' AND st.actual_arrival IS NOT NULL AND st.planned_arrival IS NOT NULL
            GROUP BY town HAVING COUNT(*) >= 5 ORDER BY avg_arrival_delay DESC LIMIT 12""", params(f));
    }

    public List<Map<String, Object>> byDriver(Filter f) {
        return Sql.maps("WITH ft AS (" + TRIPS + """
            )
            SELECT d.id, d.full_name, COUNT(DISTINCT ft.id) AS trips,
                   COALESCE(SUM(s.status = 'DELIVERED'), 0) AS delivered,
                   ROUND(100.0 * SUM(s.status = 'DELIVERED' AND s.delivered_at <= s.deadline)
                         / NULLIF(SUM(s.status IN ('DELIVERED', 'FAILED')), 0), 1) AS on_time_rate,
                   COALESCE(SUM(s.status = 'FAILED'), 0) AS failed
            FROM ft JOIN drivers d ON d.id = ft.driver_id LEFT JOIN shipments s ON s.trip_id = ft.id
            GROUP BY d.id, d.full_name ORDER BY on_time_rate IS NULL, on_time_rate, trips DESC LIMIT 25""", params(f));
    }

    public List<Map<String, Object>> failureReasons(Filter f) {
        return Sql.maps("WITH ft AS (" + TRIPS + """
            )
            SELECT s.failure_reason AS reason, COUNT(*) AS n
            FROM shipments s JOIN ft ON ft.id = s.trip_id WHERE s.status = 'FAILED' AND s.failure_reason IS NOT NULL
            GROUP BY s.failure_reason ORDER BY n DESC""", params(f));
    }

    public List<Map<String, Object>> incidentsDaily(Filter f) {
        return Sql.maps("WITH ft AS (" + TRIPS + ")\n"
            + "SELECT DATE_FORMAT(CONVERT_TZ(i.detected_at, '+00:00', " + IST + "), '%Y-%m-%d') AS day, i.type, COUNT(*) AS n\n"
            + "FROM incidents i JOIN ft ON ft.id = i.trip_id GROUP BY day, i.type ORDER BY day", params(f));
    }

    public List<Map<String, Object>> incidentTypes(Filter f) {
        return Sql.maps("WITH ft AS (" + TRIPS + """
            )
            SELECT i.type, COUNT(*) AS n FROM incidents i JOIN ft ON ft.id = i.trip_id GROUP BY i.type ORDER BY n DESC""", params(f));
    }

    public List<Map<String, Object>> tripsForExport(Filter f) {
        String local = "CONVERT_TZ(%s, '+00:00', " + IST + ")";
        return Sql.maps("WITH ft AS (" + TRIPS + ")\n"
            + "SELECT ft.code, w.code AS warehouse, v.registration AS vehicle, d.full_name AS driver, ft.status,\n"
            + "       DATE_FORMAT(" + local.formatted("ft.planned_start") + ", '%Y-%m-%d %H:%i') AS planned_start,\n"
            + "       DATE_FORMAT(" + local.formatted("ft.actual_start") + ", '%Y-%m-%d %H:%i') AS actual_start,\n"
            + "       DATE_FORMAT(" + local.formatted("ft.actual_end") + ", '%Y-%m-%d %H:%i') AS actual_end,\n"
            + """
                   ROUND(TIMESTAMPDIFF(SECOND, ft.planned_start, ft.planned_end) / 60) AS planned_min,
                   ROUND(TIMESTAMPDIFF(SECOND, ft.actual_start, ft.actual_end) / 60) AS actual_min,
                   (SELECT COUNT(*) FROM trip_stops st WHERE st.trip_id = ft.id AND st.kind = 'DELIVERY') AS stops,
                   (SELECT COUNT(*) FROM shipments s WHERE s.trip_id = ft.id AND s.status = 'DELIVERED') AS delivered,
                   (SELECT COUNT(*) FROM shipments s WHERE s.trip_id = ft.id AND s.status = 'FAILED') AS failed,
                   (SELECT COUNT(*) FROM shipments s WHERE s.trip_id = ft.id AND s.delivered_at > s.deadline) AS late,
                   (SELECT COUNT(*) FROM incidents i WHERE i.trip_id = ft.id) AS incidents,
                   ft.risk_score
            FROM ft JOIN warehouses w ON w.id = ft.warehouse_id JOIN vehicles v ON v.id = ft.vehicle_id JOIN drivers d ON d.id = ft.driver_id
            ORDER BY ft.planned_start""", params(f));
    }
}
