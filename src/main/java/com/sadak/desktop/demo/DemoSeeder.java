package com.sadak.desktop.demo;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GeoPoint;
import com.sadak.desktop.core.RouteLine;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.DriverDao;
import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.dao.UserDao;
import com.sadak.desktop.dao.VehicleDao;
import com.sadak.desktop.dao.WarehouseDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.Role;
import com.sadak.desktop.model.RouteVersion;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.model.User;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.service.TripService;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Fills an empty database with a working day in Punjab: six warehouses, trucks and drivers, eight weeks of
 * history, parcels waiting to be planned and ten trips, most already on the road.
 */
public class DemoSeeder {

    private static final Logger log = Logger.getLogger(DemoSeeder.class.getName());
    public static final String DEMO_DRIVER_USERNAME = "driver";

    private final WarehouseDao warehouses;
    private final VehicleDao vehicles;
    private final DriverDao drivers;
    private final UserDao users;
    private final ShipmentDao shipments;
    private final TripDao trips;
    private final TripService tripService;
    private final DemoFactory factory;
    private final HistoryGenerator history;
    private final SimClock clock;
    private final ClockKeeper clockKeeper;
    private final int historyDays;
    private final Random random = new Random(20261021L);

    public DemoSeeder(WarehouseDao warehouses, VehicleDao vehicles, DriverDao drivers, UserDao users, ShipmentDao shipments,
                      TripDao trips, TripService tripService, DemoFactory factory, HistoryGenerator history, SimClock clock,
                      ClockKeeper clockKeeper, int historyDays) {
        this.warehouses = warehouses;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.users = users;
        this.shipments = shipments;
        this.trips = trips;
        this.tripService = tripService;
        this.factory = factory;
        this.history = history;
        this.clock = clock;
        this.clockKeeper = clockKeeper;
        this.historyDays = historyDays;
    }

    public boolean needed() {
        return Db.read(() -> warehouses.count() == 0);
    }

    public void seed() {
        long started = System.currentTimeMillis();
        alignClockToWorkingDay();
        Db.tx(() -> {
            Map<String, Warehouse> byCode = seedReference();
            history.generate(clock.now(), historyDays);
            seedUnplannedShipments(byCode);
            seedLiveTrips(byCode);
        });
        log.info("Demo data seeded in " + (System.currentTimeMillis() - started) / 1000 + " s");
    }

    /** The demo always starts on a working morning. */
    private void alignClockToWorkingDay() {
        ZonedDateTime local = clock.now().atZone(Fmt.ZONE);
        LocalTime t = local.toLocalTime();
        if (t.isAfter(LocalTime.of(8, 0)) && t.isBefore(LocalTime.of(15, 0))) {
            return;
        }
        LocalDate day = t.isBefore(LocalTime.of(8, 0)) ? local.toLocalDate() : local.toLocalDate().plusDays(1);
        Instant target = day.atTime(9, 40).atZone(Fmt.ZONE).toInstant();
        clock.advance(Duration.between(clock.now(), target));
        clockKeeper.saveControls();
    }

    private Map<String, Warehouse> seedReference() {
        user("dispatcher", "Simran Kaur", Role.DISPATCHER, null);
        user("dispatcher2", "Vikram Bedi", Role.DISPATCHER, null);
        long driverUserId = user(DEMO_DRIVER_USERNAME, "Gurpreet Singh", Role.DRIVER, null);
        Map<String, Warehouse> byCode = new HashMap<>();
        for (DemoData.WarehouseSeed s : DemoData.WAREHOUSES) {
            Warehouse w = new Warehouse();
            w.code = s.code();
            w.name = s.name();
            w.city = s.city();
            w.address = s.address();
            w.lat = s.lat();
            w.lng = s.lng();
            warehouses.insert(w);
            byCode.put(w.code, w);
        }
        String[] series = {"GX", "DK", "CF", "HB", "AT", "MZ", "KR", "BS"};
        int n = 0;
        for (DemoData.WarehouseSeed s : DemoData.WAREHOUSES) {
            int count = s.code().equals("LDH") || s.code().equals("JUC") ? 5 : 4;
            for (int i = 0; i < count; i++) {
                DemoData.VehicleType type = DemoData.VEHICLE_TYPES.get((n + i) % DemoData.VEHICLE_TYPES.size());
                Vehicle v = new Vehicle();
                v.registration = s.regPrefix() + " " + series[(n * 3 + i) % series.length] + " " + String.format("%04d", 1000 + random.nextInt(8999));
                v.type = type.name();
                v.capacityKg = type.capacityKg();
                v.homeWarehouseId = byCode.get(s.code()).id;
                v.lastLat = s.lat();
                v.lastLng = s.lng();
                vehicles.insert(v);
            }
            n++;
        }
        LocalDate today = LocalDate.ofInstant(clock.now(), Fmt.ZONE);
        int d = 0;
        for (String name : DemoData.DRIVER_NAMES) {
            DemoData.WarehouseSeed s = DemoData.WAREHOUSES.get(d % DemoData.WAREHOUSES.size());
            Driver driver = new Driver();
            driver.fullName = name;
            driver.licenseExpiry = switch (name) {
                case "Iqbal Singh" -> today.minusDays(24);                    // expired: shows the eligibility check
                case "Satnam Virk", "Ravinder Kumar" -> today.plusDays(19);   // expiring soon
                default -> today.plusYears(1 + random.nextInt(6)).plusDays(random.nextInt(300));
            };
            driver.licenseNumber = s.regPrefix().replace(" ", "") + " " + (2008 + random.nextInt(15)) + " " + String.format("%07d", random.nextInt(9_999_999));
            driver.phone = "+91 9" + String.format("%09d", random.nextInt(999_999_999));
            driver.homeWarehouseId = byCode.get(s.code()).id;
            if (name.equals("Gurpreet Singh")) {
                driver.userId = driverUserId;
            }
            drivers.insert(driver);
            d++;
        }
        return byCode;
    }

    private long user(String username, String name, Role role, Long warehouseId) {
        User u = new User();
        u.username = username;
        u.email = username + "@sadak.example";
        u.fullName = name;
        u.role = role;
        u.warehouseId = warehouseId;
        return users.insert(u);
    }

    private void seedUnplannedShipments(Map<String, Warehouse> byCode) {
        Instant now = clock.now();
        Map<String, Integer> counts = Map.of("LDH", 12, "JUC", 9, "MOH", 6, "PTA", 4);
        counts.forEach((code, count) -> {
            List<DemoData.TownSeed> towns = DemoData.townsOf(code);
            for (int i = 0; i < count; i++) {
                DemoData.TownSeed town = towns.get(random.nextInt(towns.size()));
                Instant deadline = now.plus(Duration.ofMinutes(240 + random.nextInt(360))).truncatedTo(ChronoUnit.MINUTES);
                factory.shipment(byCode.get(code), town, deadline, now.minus(Duration.ofMinutes(30 + random.nextInt(120))), 40 + random.nextInt(360));
            }
        });
    }

    private record LivePlan(String warehouse, List<String> towns, int stopsPerTown, int startedMinutesAgo,
                            int stopsDone, int slackMin, String driverName, boolean autoComplete) {
    }

    private void seedLiveTrips(Map<String, Warehouse> byCode) {
        List<LivePlan> plans = List.of(
            new LivePlan("LDH", List.of("Jagraon", "Moga"), 2, 38, 1, 9, "Manpreet Gill", true),
            new LivePlan("JUC", List.of("Phagwara", "Nawanshahr"), 2, 22, 0, 50, "Harjit Kaur", true),
            new LivePlan("ASR", List.of("Jandiala Guru", "Rayya", "Tarn Taran"), 1, 12, 0, 45, "Kulwant Brar", true),
            new LivePlan("PTA", List.of("Rajpura", "Sirhind"), 2, 34, 1, 40, "Rajvir Sidhu", true),
            new LivePlan("BTI", List.of("Rampura Phul", "Mansa"), 2, 6, 0, 55, "Amandeep Sandhu", true),
            new LivePlan("MOH", List.of("Kharar", "Kurali", "Ropar"), 1, 31, 1, 35, "Sukhwinder Dhillon", true),
            new LivePlan("LDH", List.of("Doraha", "Khanna"), 2, 16, 0, 30, "Baljinder Singh", true),
            new LivePlan("JUC", List.of("Kapurthala", "Kartarpur"), 2, -15, 0, 60, "Jaswinder Kaur", true),
            new LivePlan("ASR", List.of("Batala", "Gurdaspur"), 2, -40, 0, 70, "Navdeep Cheema", true),
            new LivePlan("LDH", List.of("Samrala", "Payal"), 2, -8, 0, 60, "Gurpreet Singh", false));
        Instant now = clock.now();
        Set<Long> usedVehicles = new HashSet<>();
        List<Vehicle> allVehicles = vehicles.all();
        for (LivePlan p : plans) {
            Warehouse w = byCode.get(p.warehouse());
            Driver driver = drivers.byName(p.driverName()).orElseThrow();
            Vehicle vehicle = allVehicles.stream()
                .filter(v -> v.homeWarehouseId == w.id && !usedVehicles.contains(v.id))
                .findFirst().orElseThrow();
            usedVehicles.add(vehicle.id);
            List<Long> ids = new ArrayList<>();
            int load = 0;
            for (String townName : p.towns()) {
                DemoData.TownSeed town = DemoData.town(townName);
                for (int s = 0; s < p.stopsPerTown(); s++) {
                    int perStop = 1 + random.nextInt(2);
                    for (int k = 0; k < perStop; k++) {
                        int weight = 40 + random.nextInt(260);
                        if (load + weight > vehicle.capacityKg * 0.9) {
                            break;
                        }
                        Shipment sh = factory.shipment(w, town, now.plus(Duration.ofHours(8)), now.minus(Duration.ofHours(14)), weight);
                        ids.add(sh.id);
                        load += weight;
                    }
                }
            }
            Instant plannedStart = now.minus(Duration.ofMinutes(p.startedMinutesAgo()));
            Trip trip = tripService.plan(new TripService.PlanRequest(w.id, ids, vehicle.id, driver.id, plannedStart, p.autoComplete()));
            Trip loaded = trips.get(trip.id);
            for (Shipment sh : shipments.byTrip(trip.id)) {
                TripStop stop = loaded.stop(sh.stopId);
                sh.changeDeadline(stop.plannedArrival.plus(Duration.ofMinutes(p.slackMin() + random.nextInt(10))).truncatedTo(ChronoUnit.MINUTES));
                shipments.update(sh);
            }
            if (p.startedMinutesAgo() > 0) {
                tripService.start(trip.id);
                rewindStart(trip.id, plannedStart, p.stopsDone(), now);
            }
        }
    }

    /** Pretends the trip left a while ago: back-dates its start, finishes the first stops and places the truck. */
    private void rewindStart(long tripId, Instant departedAt, int stopsDone, Instant now) {
        Trip t = trips.lock(tripId);
        t.actualStart = departedAt;
        trips.update(t);
        RouteVersion rv = trips.activeRoute(tripId).orElseThrow();
        RouteLine line = RouteLine.fromEncoded(rv.geometry);
        List<Integer> legDist = rv.legDistances();
        double scale = line.length() / legDist.stream().mapToDouble(Integer::doubleValue).sum();
        for (int i = 0; i < stopsDone && i < t.stops.size(); i++) {
            TripStop stop = t.stops.get(i);
            Instant arrived = stop.plannedArrival.isBefore(now) ? stop.plannedArrival : now.minus(Duration.ofMinutes(12));
            stop.status = StopStatus.COMPLETED;
            stop.actualArrival = arrived;
            stop.actualDeparture = arrived.plus(Duration.ofMinutes(stop.serviceMin));
            trips.updateStop(stop);
            for (Shipment sh : shipments.byStop(stop.id)) {
                sh.status = ShipmentStatus.DELIVERED;
                sh.deliveredAt = arrived.plus(Duration.ofMinutes(3));
                sh.attempts = 1;
                shipments.update(sh);
            }
        }
        int leg = Math.min(stopsDone, legDist.size() - 1);
        double legStart = 0;
        for (int i = 0; i < leg; i++) {
            legStart += legDist.get(i) * scale;
        }
        Instant legDeparture = stopsDone == 0 ? departedAt : t.stops.get(stopsDone - 1).actualDeparture;
        double legSeconds = rv.legDurations().get(leg);
        double fraction = Math.max(0.05, Math.min(0.8, Duration.between(legDeparture, now).toSeconds() / Math.max(60, legSeconds)));
        GeoPoint pos = line.pointAt(legStart + legDist.get(leg) * scale * fraction);
        vehicles.recordPosition(t.vehicleId, pos.lat(), pos.lng(), now);
    }
}
