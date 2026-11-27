package com.sadak.desktop.demo;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.dao.ComplaintDao;
import com.sadak.desktop.dao.DriverDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.dao.UserDao;
import com.sadak.desktop.dao.WarehouseDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.Role;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.User;
import com.sadak.desktop.model.Warehouse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The sign-in screen's choices: be the dispatcher, a warehouse desk, or one of the drivers. */
public class DemoAccounts {

    public record WarehouseOption(long warehouseId, String name, String city, String code, long trucksOut, long openComplaints) {
    }

    public record DriverOption(long driverId, String name, String city, String tripCode, String plate, String when, boolean manual) {
    }

    private final UserDao users;
    private final WarehouseDao warehouses;
    private final DriverDao drivers;
    private final TripDao trips;
    private final ComplaintDao complaints;
    private final DemoDesk desk;

    public DemoAccounts(UserDao users, WarehouseDao warehouses, DriverDao drivers, TripDao trips, ComplaintDao complaints, DemoDesk desk) {
        this.users = users;
        this.warehouses = warehouses;
        this.drivers = drivers;
        this.trips = trips;
        this.complaints = complaints;
        this.desk = desk;
    }

    public User dispatcher() {
        return Db.read(() -> users.byUsername("dispatcher").orElseThrow());
    }

    public List<WarehouseOption> warehouseOptions() {
        return Db.read(() -> {
            Map<Long, Long> out = trips.byStatuses(List.of(TripStatus.IN_PROGRESS)).stream()
                .collect(Collectors.groupingBy(t -> t.warehouseId, Collectors.counting()));
            List<WarehouseOption> list = new ArrayList<>();
            for (Warehouse w : warehouses.active()) {
                list.add(new WarehouseOption(w.id, w.name, w.city, w.code, out.getOrDefault(w.id, 0L), complaints.countOpen(w.id)));
            }
            return list;
        });
    }

    public User warehouseAccount(long warehouseId) {
        return desk.accountFor(warehouseId);
    }

    /** Gurpreet first (his trip waits for you at every stop), then every driver with a live trip. */
    public List<DriverOption> driverOptions() {
        return Db.read(() -> {
            Long manualId = users.byUsername(DemoSeeder.DEMO_DRIVER_USERNAME).map(u -> u.driverId).orElse(null);
            Map<Long, DriverOption> out = new LinkedHashMap<>();
            List<Trip> live = new ArrayList<>(trips.byStatuses(List.of(TripStatus.IN_PROGRESS, TripStatus.PLANNED)));
            live.stream().filter(t -> manualId != null && t.driverId == manualId).findFirst()
                .ifPresent(t -> out.put(manualId, option(t, true)));
            if (manualId != null && !out.containsKey(manualId)) {
                Driver d = drivers.get(manualId);
                out.put(manualId, new DriverOption(d.id, d.fullName, d.homeCity, null, null, "No trip right now", true));
            }
            live.sort((a, b) -> Boolean.compare(a.status != TripStatus.IN_PROGRESS, b.status != TripStatus.IN_PROGRESS));
            for (Trip t : live) {
                out.putIfAbsent(t.driverId, option(t, false));
            }
            return List.copyOf(out.values());
        });
    }

    private DriverOption option(Trip t, boolean manual) {
        String when = t.status == TripStatus.IN_PROGRESS ? "On the road" : "Leaves " + Fmt.time(t.plannedStart);
        return new DriverOption(t.driverId, t.driver.fullName, t.warehouse.city, t.code, t.vehicle.registration, when, manual);
    }

    /** The driver's own account, created the first time someone signs in as them. */
    public User driverAccount(long driverId) {
        return Db.tx(() -> {
            Driver d = drivers.get(driverId);
            if (d.userId != null) {
                return users.find(d.userId).orElseThrow();
            }
            User u = new User();
            u.username = "driver-" + d.id;
            u.email = "driver" + d.id + "@sadak.example";
            u.fullName = d.fullName;
            u.role = Role.DRIVER;
            users.insert(u);
            Sql.update("UPDATE drivers SET user_id = ? WHERE id = ?", u.id, d.id);
            return users.find(u.id).orElseThrow();
        });
    }
}
