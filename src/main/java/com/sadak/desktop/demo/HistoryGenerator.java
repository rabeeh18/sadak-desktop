package com.sadak.desktop.demo;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GeoPoint;
import com.sadak.desktop.db.Sql;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Weeks of finished trips for the analytics screen, written with JDBC batch inserts (thousands of rows in
 * a few round trips). Some towns and one depot run slower than planned, so the reports have something to find.
 */
public class HistoryGenerator {

    private static final Logger log = Logger.getLogger(HistoryGenerator.class.getName());
    private static final double PLAN_SPEED_KPH = 42;
    private static final double ROAD_FACTOR = 1.3;

    private final Random random = new Random(42);

    private record Res(long id, long warehouseId) {
    }

    private record WarehouseRow(long id, String code, double lat, double lng) {
    }

    private final List<Object[]> tripRows = new ArrayList<>();
    private final List<Object[]> stopRows = new ArrayList<>();
    private final List<Object[]> shipmentRows = new ArrayList<>();
    private final List<Object[]> assignmentRows = new ArrayList<>();
    private final List<Object[]> proofRows = new ArrayList<>();
    private final List<Object[]> breachRows = new ArrayList<>();
    private final List<Object[]> incidentRows = new ArrayList<>();
    private final List<Object[]> actionRows = new ArrayList<>();
    private final List<Object[]> maintenanceRows = new ArrayList<>();

    private long nextTripId;
    private long nextStopId;
    private long nextShipmentId;
    private long nextIncidentId;
    private long nextTripCode;
    private long nextTracking;
    private long nextIncidentCode;

    /** Runs inside the seeding transaction. */
    public void generate(Instant now, int days) {
        Map<String, WarehouseRow> warehouses = Sql.list("SELECT id, code, lat, lng FROM warehouses",
                rs -> new WarehouseRow(rs.getLong(1), rs.getString(2), rs.getDouble(3), rs.getDouble(4)))
            .stream().collect(Collectors.toMap(WarehouseRow::code, w -> w));
        Map<Long, List<Res>> vehiclesByWh = Sql.list("SELECT id, home_warehouse_id FROM vehicles ORDER BY id",
            rs -> new Res(rs.getLong(1), rs.getLong(2))).stream().collect(Collectors.groupingBy(Res::warehouseId));
        Map<Long, List<Res>> driversByWh = Sql.list(
                "SELECT id, home_warehouse_id FROM drivers WHERE license_expiry > CURRENT_DATE - INTERVAL 400 DAY ORDER BY id",
                rs -> new Res(rs.getLong(1), rs.getLong(2))).stream().collect(Collectors.groupingBy(Res::warehouseId));
        List<String> dispatchers = List.of("dispatcher", "dispatcher2");
        int estTrips = days * warehouses.size() * 4 + 50;
        nextTripId = Sql.count("SELECT COALESCE(MAX(id), 0) + 1 FROM trips");
        nextStopId = Sql.count("SELECT COALESCE(MAX(id), 0) + 1 FROM trip_stops");
        nextShipmentId = Sql.count("SELECT COALESCE(MAX(id), 0) + 1 FROM shipments");
        nextIncidentId = Sql.count("SELECT COALESCE(MAX(id), 0) + 1 FROM incidents");
        nextTripCode = Sql.reserve("trip", estTrips);
        nextTracking = Sql.reserve("tracking", estTrips * 12);
        nextIncidentCode = Sql.reserve("incident", estTrips);
        LocalDate today = LocalDate.ofInstant(now, Fmt.ZONE);
        int tripCount = 0;
        List<WarehouseRow> ordered = new ArrayList<>(warehouses.values());
        ordered.sort((a, b) -> Long.compare(a.id(), b.id()));
        for (int back = days; back >= 1; back--) {
            LocalDate day = today.minusDays(back);
            boolean sunday = day.getDayOfWeek() == DayOfWeek.SUNDAY;
            boolean monday = day.getDayOfWeek() == DayOfWeek.MONDAY;
            for (WarehouseRow w : ordered) {
                int count = sunday ? 1 + random.nextInt(2) : (monday ? 3 + random.nextInt(2) : 2 + random.nextInt(3));
                List<Res> vs = vehiclesByWh.getOrDefault(w.id(), List.of());
                List<Res> ds = driversByWh.getOrDefault(w.id(), List.of());
                if (vs.isEmpty() || ds.isEmpty()) {
                    continue;
                }
                for (int k = 0; k < Math.min(count, Math.min(vs.size(), ds.size())); k++) {
                    Res vehicle = vs.get((k + back) % vs.size());
                    Res driver = ds.get((k + back * 3) % ds.size());
                    Instant start = day.atTime(8, 15).atZone(Fmt.ZONE).toInstant().plus(Duration.ofMinutes(k * 55L + random.nextInt(40)));
                    buildTrip(w, vehicle.id(), driver.id(), start, dispatchers);
                    tripCount++;
                }
            }
        }
        seedMaintenance(vehiclesByWh, today, days);
        flush();
        log.info("History generated: " + tripCount + " trips over " + days + " days");
    }

    private void buildTrip(WarehouseRow w, long vehicleId, long driverId, Instant plannedStart, List<String> dispatchers) {
        long tripId = nextTripId++;
        long codeNo = nextTripCode++;
        List<DemoData.TownSeed> towns = new ArrayList<>(DemoData.townsOf(w.code()));
        Collections.shuffle(towns, random);
        int townCount = 1 + random.nextInt(2);
        int stopsPerTown = 1 + random.nextInt(3);
        double warehouseBias = w.code().equals("BTI") ? 1.10 : 1.0;
        GeoPoint prev = new GeoPoint(w.lat(), w.lng());
        Instant plannedClock = plannedStart;
        Instant actualClock = plannedStart.plus(Duration.ofMinutes(random.nextInt(12)));
        Instant actualStart = actualClock;
        int seq = 1;
        int lateCount = 0;
        int failedStops = 0;
        int worstLate = 0;
        int totalWeight = 0;
        boolean breakdown = random.nextDouble() < 0.025;
        int breakdownAtSeq = 2;
        String lastTown = "";
        for (int t = 0; t < townCount; t++) {
            DemoData.TownSeed town = towns.get(t);
            lastTown = town.town();
            double townBias = switch (town.town()) {
                case "Moga" -> 1.24;
                case "Gurdaspur" -> 1.16;
                case "Zirakpur" -> 1.12;
                default -> 1.0;
            };
            for (int s = 0; s < stopsPerTown; s++) {
                String street = DemoData.STREETS.get(random.nextInt(DemoData.STREETS.size()));
                GeoPoint loc = new GeoPoint(town.lat() + (random.nextDouble() - 0.5) * 0.012, town.lng() + (random.nextDouble() - 0.5) * 0.012);
                double km = prev.distanceTo(loc) / 1000 * ROAD_FACTOR;
                long plannedDrive = Math.round(km / PLAN_SPEED_KPH * 3600);
                long actualDrive = Math.round(plannedDrive * townBias * warehouseBias * (0.92 + random.nextDouble() * 0.23));
                int service = 8 + random.nextInt(5);
                long actualService = Math.round(service * 60 * (0.8 + random.nextDouble() * 0.8));
                plannedClock = plannedClock.plusSeconds(plannedDrive);
                Instant plannedArrival = plannedClock;
                plannedClock = plannedClock.plus(Duration.ofMinutes(service));
                actualClock = actualClock.plusSeconds(actualDrive);
                if (breakdown && seq == breakdownAtSeq) {
                    actualClock = actualClock.plus(Duration.ofMinutes(70 + random.nextInt(60)));
                }
                Instant arrival = actualClock;
                actualClock = actualClock.plusSeconds(actualService);
                Instant departure = actualClock;
                boolean failed = random.nextDouble() < 0.035;
                long stopId = nextStopId++;
                String business = DemoData.BUSINESS_PREFIXES.get(random.nextInt(DemoData.BUSINESS_PREFIXES.size())) + " "
                    + DemoData.BUSINESS_KINDS.get(random.nextInt(DemoData.BUSINESS_KINDS.size()));
                String name = town.town() + " — " + business;
                String address = street + ", " + town.town() + ", Punjab " + town.pin();
                stopRows.add(new Object[] {stopId, tripId, seq, "DELIVERY", name, address, loc.lat(), loc.lng(), service,
                    plannedArrival, arrival, arrival, departure, failed ? "FAILED" : "COMPLETED"});
                if (!failed) {
                    proofRows.add(new Object[] {stopId, recipientName(), null, loc.lat(), loc.lng(), "system", departure.minusSeconds(60)});
                } else {
                    failedStops++;
                }
                int perStop = 1 + random.nextInt(2);
                for (int p = 0; p < perStop; p++) {
                    long shipmentId = nextShipmentId++;
                    int weight = 40 + random.nextInt(320);
                    totalWeight += weight;
                    Instant deadline = plannedArrival.plus(Duration.ofMinutes(25 + random.nextInt(70)));
                    Instant delivered = failed ? null : departure.minusSeconds(120);
                    boolean late = delivered != null && delivered.isAfter(deadline);
                    String reason = failed ? DemoData.FAILURE_REASONS.get(random.nextInt(DemoData.FAILURE_REASONS.size())) : null;
                    shipmentRows.add(new Object[] {shipmentId, "FL" + nextTracking++, w.id(), recipientName(), null,
                        name, address, town.pin(), loc.lat(), loc.lng(), weight, deadline,
                        failed ? "FAILED" : "DELIVERED", tripId, stopId, delivered, reason, 1, late || failed,
                        plannedStart.minus(Duration.ofHours(18))});
                    if (late) {
                        int minutesLate = (int) Duration.between(deadline, delivered).toMinutes();
                        lateCount++;
                        worstLate = Math.max(worstLate, minutesLate);
                        breachRows.add(new Object[] {shipmentId, tripId, deadline, delivered, minutesLate, "LATE_DELIVERY"});
                    }
                    if (failed) {
                        breachRows.add(new Object[] {shipmentId, tripId, deadline, departure,
                            (int) Math.max(0, Duration.between(deadline, departure).toMinutes()), "FAILED"});
                    }
                }
                prev = loc;
                seq++;
            }
        }
        Instant actualEnd = actualClock;
        int score = Math.min(100, (breakdown ? 60 : 0) + Math.min(45, worstLate * 3 / 2) + (failedStops > 0 ? 15 : 0));
        String band = breakdown || worstLate >= 5 ? "HIGH" : worstLate > 0 || failedStops > 0 ? "MEDIUM" : "LOW";
        tripRows.add(new Object[] {tripId, "TR-" + codeNo, w.id(), vehicleId, driverId, "COMPLETED", plannedStart,
            plannedClock, actualStart, actualEnd, totalWeight, score, band, actualEnd, "system", plannedStart.minus(Duration.ofHours(14))});
        assignmentRows.add(new Object[] {tripId, vehicleId, driverId, "Initial assignment", "dispatcher", plannedStart.minus(Duration.ofHours(14))});
        if (worstLate >= 5 && random.nextDouble() < 0.8) {
            Instant detected = actualEnd.minus(Duration.ofMinutes(40 + random.nextInt(60)));
            addIncident("SLA_RISK", tripId, vehicleId, lateCount + " deliveries projected late on TR-" + codeNo + " towards " + lastTown,
                detected, dispatchers, "Customers informed of revised arrival; driver confirmed");
        }
        if (breakdown) {
            Instant detected = actualStart.plus(Duration.ofMinutes(50 + random.nextInt(40)));
            addIncident("BREAKDOWN", tripId, vehicleId, "Vehicle broke down on TR-" + codeNo, detected, dispatchers,
                "Remaining stops moved to a replacement vehicle");
            maintenanceRows.add(new Object[] {vehicleId, "BREAKDOWN", "Breakdown during TR-" + codeNo, detected,
                detected.plus(Duration.ofHours(6 + random.nextInt(30))), "dispatcher"});
        } else if (random.nextDouble() < 0.03) {
            Instant detected = actualStart.plus(Duration.ofMinutes(30 + random.nextInt(60)));
            addIncident(random.nextBoolean() ? "ROUTE_DEVIATION" : "LOCATION_STALE", tripId, vehicleId,
                "Vehicle on TR-" + codeNo + " needed checking", detected, dispatchers, "Driver confirmed diversion around road works");
        }
    }

    private void addIncident(String type, long tripId, long vehicleId, String title, Instant detected,
                             List<String> dispatchers, String resolution) {
        long id = nextIncidentId++;
        String owner = dispatchers.get(random.nextInt(dispatchers.size()));
        Instant ack = detected.plus(Duration.ofMinutes(1 + random.nextInt(9)));
        Instant resolved = ack.plus(Duration.ofMinutes(8 + random.nextInt(type.equals("BREAKDOWN") ? 110 : 60)));
        incidentRows.add(new Object[] {id, "INC-" + nextIncidentCode++, type, "HIGH", "RESOLVED", tripId, vehicleId, title,
            detected, detected, ack, owner, resolved, resolution});
        actionRows.add(new Object[] {id, "ACKNOWLEDGED", null, owner, ack});
        actionRows.add(new Object[] {id, "CONTACTED_DRIVER", "Called driver for an update", owner, ack.plus(Duration.ofMinutes(3))});
        actionRows.add(new Object[] {id, "RESOLVED", resolution, owner, resolved});
    }

    private void seedMaintenance(Map<Long, List<Res>> vehiclesByWh, LocalDate today, int days) {
        for (List<Res> list : vehiclesByWh.values()) {
            for (Res v : list) {
                for (int back = days - random.nextInt(14); back > 2; back -= 18 + random.nextInt(10)) {
                    Instant start = today.minusDays(back).atTime(18, 30).atZone(Fmt.ZONE).toInstant();
                    maintenanceRows.add(new Object[] {v.id(), "SCHEDULED", "Scheduled service", start,
                        start.plus(Duration.ofHours(5 + random.nextInt(8))), "dispatcher"});
                }
            }
        }
    }

    private String recipientName() {
        return DemoData.DRIVER_NAMES.get(random.nextInt(DemoData.DRIVER_NAMES.size())).split(" ")[0] + " "
            + DemoData.BUSINESS_PREFIXES.get(random.nextInt(DemoData.BUSINESS_PREFIXES.size()));
    }

    private void flush() {
        Sql.batch("""
            INSERT INTO trips (id, code, warehouse_id, vehicle_id, driver_id, status, planned_start, planned_end,
                actual_start, actual_end, total_weight_kg, risk_score, risk_band, risk_evaluated_at, created_by, created_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", tripRows);
        Sql.batch("""
            INSERT INTO trip_stops (id, trip_id, seq, kind, name, address, lat, lng, service_min, planned_arrival, eta,
                actual_arrival, actual_departure, status)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", stopRows);
        Sql.batch("""
            INSERT INTO shipments (id, tracking_no, origin_warehouse_id, recipient_name, recipient_phone, dest_name,
                dest_address, dest_pin, dest_lat, dest_lng, weight_kg, deadline, status, trip_id, stop_id, delivered_at,
                failure_reason, attempts, was_delayed, created_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", shipmentRows);
        Sql.batch("INSERT INTO trip_assignments (trip_id, vehicle_id, driver_id, reason, assigned_by, assigned_at) VALUES (?,?,?,?,?,?)", assignmentRows);
        Sql.batch("INSERT INTO delivery_proofs (stop_id, recipient_name, note, lat, lng, captured_by, captured_at) VALUES (?,?,?,?,?,?,?)", proofRows);
        Sql.batch("INSERT INTO sla_breach_events (shipment_id, trip_id, deadline, breached_at, minutes_late, kind) VALUES (?,?,?,?,?,?)", breachRows);
        Sql.batch("""
            INSERT INTO incidents (id, code, type, severity, status, trip_id, vehicle_id, title, detected_at, last_detected_at,
                acknowledged_at, owner_username, resolved_at, resolution)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", incidentRows);
        Sql.batch("INSERT INTO incident_actions (incident_id, action, note, actor, performed_at) VALUES (?,?,?,?,?)", actionRows);
        Sql.batch("INSERT INTO maintenance_records (vehicle_id, kind, reason, started_at, ended_at, created_by) VALUES (?,?,?,?,?,?)", maintenanceRows);
        List.of(tripRows, stopRows, shipmentRows, assignmentRows, proofRows, breachRows, incidentRows, actionRows, maintenanceRows)
            .forEach(List::clear);
    }
}
