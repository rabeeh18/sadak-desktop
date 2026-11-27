package com.sadak.desktop.demo;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.DriverDao;
import com.sadak.desktop.dao.MaintenanceDao;
import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.dao.UserDao;
import com.sadak.desktop.dao.VehicleDao;
import com.sadak.desktop.dao.WarehouseDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.DriverStatus;
import com.sadak.desktop.model.MaintenanceRecord;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.VehicleStatus;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.service.FleetService;
import com.sadak.desktop.service.TripService;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * Keeps the demo alive: during working hours each warehouse keeps two or three trucks out, repaired trucks
 * come back from the workshop, and a quiet night is skipped to the next morning.
 */
public class DemoOperations {

    private static final Logger log = Logger.getLogger(DemoOperations.class.getName());
    private static final LocalTime DAY_START = LocalTime.of(7, 30);
    private static final LocalTime LAST_DISPATCH = LocalTime.of(17, 30);
    private static final LocalTime NIGHT = LocalTime.of(19, 30);
    private static final Duration WORKSHOP_TIME = Duration.ofHours(5);

    private final WarehouseDao warehouses;
    private final VehicleDao vehicles;
    private final DriverDao drivers;
    private final TripDao trips;
    private final ShipmentDao shipments;
    private final MaintenanceDao maintenance;
    private final UserDao users;
    private final TripService tripService;
    private final FleetService fleet;
    private final DemoFactory factory;
    private final SimClock clock;
    private final ClockKeeper clockKeeper;
    private final Map<Long, Instant> lastDispatch = new HashMap<>();

    public DemoOperations(WarehouseDao warehouses, VehicleDao vehicles, DriverDao drivers, TripDao trips, ShipmentDao shipments,
                          MaintenanceDao maintenance, UserDao users, TripService tripService, FleetService fleet,
                          DemoFactory factory, SimClock clock, ClockKeeper clockKeeper) {
        this.warehouses = warehouses;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.trips = trips;
        this.shipments = shipments;
        this.maintenance = maintenance;
        this.users = users;
        this.tripService = tripService;
        this.fleet = fleet;
        this.factory = factory;
        this.clock = clock;
        this.clockKeeper = clockKeeper;
    }

    public synchronized void forgetAll() {
        lastDispatch.clear();
    }

    public synchronized void run() {
        if (clock.paused()) {
            return;
        }
        ZonedDateTime local = clock.now().atZone(Fmt.ZONE);
        returnRepairedVehicles();
        LocalTime t = local.toLocalTime();
        if (!t.isBefore(DAY_START) && t.isBefore(LAST_DISPATCH)) {
            dispatch(local);
        } else if (!t.isBefore(NIGHT) || t.isBefore(LocalTime.of(5, 0))) {
            skipNightIfQuiet(local);
        }
    }

    private void dispatch(ZonedDateTime local) {
        List<Trip> live = Db.read(() -> trips.byStatuses(List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS)));
        Map<Long, Long> liveByWarehouse = new HashMap<>();
        live.forEach(t -> liveByWarehouse.merge(t.warehouseId, 1L, Long::sum));
        LocalDate today = local.toLocalDate();
        Long manualId = Db.read(() -> users.byUsername(DemoSeeder.DEMO_DRIVER_USERNAME).map(u -> u.driverId).orElse(null));
        Instant now = clock.now();
        List<Warehouse> all = new ArrayList<>(Db.read(warehouses::active));
        Collections.shuffle(all, factory.random());
        for (Warehouse w : all) {
            int target = w.code.equals("LDH") || w.code.equals("JUC") ? 3 : 2;
            if (liveByWarehouse.getOrDefault(w.id, 0L) >= target) {
                continue;
            }
            Instant last = lastDispatch.get(w.id);
            if (last != null && Duration.between(last, now).toMinutes() < 25) {
                continue;
            }
            Optional<Vehicle> vehicle = Db.read(() -> vehicles.byStatus(VehicleStatus.AVAILABLE)).stream()
                .filter(v -> v.homeWarehouseId == w.id && v.simulated).findFirst();
            Optional<Driver> driver = Db.read(() -> drivers.byStatus(DriverStatus.AVAILABLE)).stream()
                .filter(d -> d.homeWarehouseId == w.id && d.licenseValidOn(today) && !Long.valueOf(d.id).equals(manualId))
                .findFirst();
            if (vehicle.isEmpty() || driver.isEmpty()) {
                continue;
            }
            lastDispatch.put(w.id, now);
            Db.tx(() -> planTrip(w, vehicle.get(), driver.get(), now));
            return; // one dispatch per step keeps routing calls within the public server's limits
        }
    }

    private void planTrip(Warehouse w, Vehicle vehicle, Driver driver, Instant now) {
        List<DemoData.TownSeed> towns = new ArrayList<>(DemoData.townsOf(w.code));
        Collections.shuffle(towns, factory.random());
        int townCount = 1 + factory.random().nextInt(2);
        List<Long> ids = new ArrayList<>();
        int load = 0;
        for (DemoData.TownSeed town : towns.subList(0, Math.min(townCount, towns.size()))) {
            int parcels = 2 + factory.random().nextInt(3);
            for (int i = 0; i < parcels; i++) {
                int weight = factory.weight();
                if (load + weight > vehicle.capacityKg * 0.9) {
                    break;
                }
                ids.add(factory.shipment(w, town, now.plus(Duration.ofHours(8)), now.minus(Duration.ofMinutes(90)), weight).id);
                load += weight;
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        Instant start = now.plus(Duration.ofMinutes(3 + factory.random().nextInt(10)));
        Trip trip = tripService.plan(new TripService.PlanRequest(w.id, ids, vehicle.id, driver.id, start, true));
        Trip loaded = trips.get(trip.id);
        boolean tight = factory.random().nextInt(4) == 0;
        for (Shipment s : shipments.byTrip(trip.id)) {
            TripStop stop = loaded.stop(s.stopId);
            int slack = tight ? 4 + factory.random().nextInt(8) : 25 + factory.random().nextInt(50);
            s.changeDeadline(stop.plannedArrival.plus(Duration.ofMinutes(slack)).truncatedTo(ChronoUnit.MINUTES));
            shipments.update(s);
        }
        log.info("Demo dispatch: " + trip.code + " from " + w.code + " with " + ids.size() + " shipments" + (tight ? " (tight deadlines)" : ""));
    }

    private void returnRepairedVehicles() {
        Instant now = clock.now();
        List<Vehicle> off = Db.read(() -> vehicles.byStatuses(List.of(VehicleStatus.BROKEN_DOWN, VehicleStatus.MAINTENANCE)));
        for (Vehicle v : off) {
            Optional<MaintenanceRecord> open = Db.read(() -> maintenance.open(v.id));
            boolean due = open.map(r -> Duration.between(r.startedAt, now).compareTo(WORKSHOP_TIME) > 0).orElse(true);
            boolean stillOnTrip = Db.read(() -> trips.liveForVehicle(v.id).isPresent());
            if (due && !stillOnTrip) {
                try {
                    fleet.returnToService(v.id);
                } catch (RuntimeException e) {
                    log.fine("Could not return " + v.registration + ": " + e.getMessage());
                }
            }
        }
    }

    private void skipNightIfQuiet(ZonedDateTime local) {
        boolean anyMoving = Db.read(() -> trips.byStatuses(List.of(TripStatus.IN_PROGRESS, TripStatus.PLANNED))).stream()
            .anyMatch(t -> t.status == TripStatus.IN_PROGRESS || t.autoCompleteStops);
        if (anyMoving) {
            return;
        }
        LocalDate day = local.toLocalTime().isBefore(LocalTime.of(5, 0)) ? local.toLocalDate() : local.toLocalDate().plusDays(1);
        Instant morning = day.atTime(7, 40).atZone(Fmt.ZONE).toInstant();
        Duration skip = Duration.between(clock.now(), morning);
        if (!skip.isNegative()) {
            clock.advance(skip);
            clockKeeper.saveControls();
            lastDispatch.clear();
            log.info("Demo: quiet night skipped to " + morning.atZone(Fmt.ZONE));
        }
    }
}
