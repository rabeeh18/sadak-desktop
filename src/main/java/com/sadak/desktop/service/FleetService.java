package com.sadak.desktop.service;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.DriverDao;
import com.sadak.desktop.dao.MaintenanceDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.dao.VehicleDao;
import com.sadak.desktop.dao.WarehouseDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.DriverStatus;
import com.sadak.desktop.model.MaintenanceRecord;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.VehicleStatus;
import com.sadak.desktop.model.Warehouse;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Warehouses, vehicles, drivers and the workshop. */
public class FleetService {

    private static final Pattern REGISTRATION = Pattern.compile("^([A-Z]{2})(\\d{1,2})([A-Z]{1,3})(\\d{1,4})$");

    private final WarehouseDao warehouses;
    private final VehicleDao vehicles;
    private final DriverDao drivers;
    private final MaintenanceDao maintenance;
    private final TripDao trips;
    private final Audit audit;
    private final SimClock clock;

    public FleetService(WarehouseDao warehouses, VehicleDao vehicles, DriverDao drivers, MaintenanceDao maintenance,
                        TripDao trips, Audit audit, SimClock clock) {
        this.warehouses = warehouses;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.maintenance = maintenance;
        this.trips = trips;
        this.audit = audit;
        this.clock = clock;
    }

    public LocalDate today() {
        return LocalDate.ofInstant(clock.now(), Fmt.ZONE);
    }

    // ---------------------------------------------------------------- warehouses

    public void updateWarehouseDesk(long id, String phone, LocalTime opens, LocalTime closes) {
        Db.tx(() -> {
            Warehouse w = warehouses.get(id);
            String number = phone == null ? "" : phone.strip();
            if (number.isEmpty()) {
                w.deskPhone = null;
                w.deskOpens = null;
                w.deskCloses = null;
            } else {
                if (!number.matches("[+0-9][0-9 -]{5,18}")) {
                    throw new BusinessException("Enter the desk phone number, for example 0175 230 1234");
                }
                if (opens == null || closes == null || !closes.isAfter(opens)) {
                    throw new BusinessException("Give desk hours, closing after opening");
                }
                w.deskPhone = number;
                w.deskOpens = opens;
                w.deskCloses = closes;
            }
            warehouses.update(w);
            audit.record("WAREHOUSE_DESK_UPDATED", "WAREHOUSE", id, w.name + " desk: "
                + (number.isEmpty() ? "removed" : number + ", " + opens + "–" + closes));
        });
    }

    public void updateWarehouse(long id, String name, String city, String address, double lat, double lng, boolean active) {
        if (name.isBlank() || city.isBlank() || address.isBlank()) {
            throw new BusinessException("Name, city and address are required");
        }
        Db.tx(() -> {
            Warehouse w = warehouses.get(id);
            w.name = name.trim();
            w.city = city.trim();
            w.address = address.trim();
            w.lat = lat;
            w.lng = lng;
            w.active = active;
            warehouses.update(w);
            audit.record("WAREHOUSE_UPDATED", "WAREHOUSE", id, "Warehouse " + w.code + " updated");
        });
    }

    public Warehouse createWarehouse(String code, String name, String city, String address, double lat, double lng) {
        String normalised = code.trim().toUpperCase();
        if (normalised.isEmpty() || name.isBlank() || city.isBlank() || address.isBlank()) {
            throw new BusinessException("Code, name, city and address are required");
        }
        return Db.tx(() -> {
            if (warehouses.byCode(normalised).isPresent()) {
                throw new BusinessException("A warehouse with code " + normalised + " already exists");
            }
            Warehouse w = new Warehouse();
            w.code = normalised;
            w.name = name.trim();
            w.city = city.trim();
            w.address = address.trim();
            w.lat = lat;
            w.lng = lng;
            warehouses.insert(w);
            audit.record("WAREHOUSE_CREATED", "WAREHOUSE", w.id, "Warehouse " + w.code + " created");
            return w;
        });
    }

    // ---------------------------------------------------------------- vehicles

    public Vehicle createVehicle(String registration, String type, int capacityKg, long warehouseId) {
        String reg = normaliseRegistration(registration);
        if (type == null || type.isBlank()) {
            throw new BusinessException("Enter the vehicle type");
        }
        if (capacityKg <= 0) {
            throw new BusinessException("Capacity must be more than 0 kg");
        }
        return Db.tx(() -> {
            if (vehicles.registrationExists(reg)) {
                throw new BusinessException("Vehicle " + reg + " is already registered");
            }
            Warehouse w = warehouses.get(warehouseId);
            Vehicle v = new Vehicle();
            v.registration = reg;
            v.type = type.trim();
            v.capacityKg = capacityKg;
            v.homeWarehouseId = w.id;
            v.lastLat = w.lat;
            v.lastLng = w.lng;
            vehicles.insert(v);
            audit.record("VEHICLE_CREATED", "VEHICLE", v.id, "Vehicle " + reg + " registered");
            return v;
        });
    }

    public void updateVehicle(long id, String type, int capacityKg, long warehouseId, boolean simulated) {
        if (capacityKg <= 0) {
            throw new BusinessException("Capacity must be more than 0 kg");
        }
        Db.tx(() -> {
            Vehicle v = vehicles.lock(id);
            v.type = type.trim();
            v.capacityKg = capacityKg;
            v.homeWarehouseId = warehouses.get(warehouseId).id;
            v.simulated = simulated;
            vehicles.update(v);
            audit.record("VEHICLE_UPDATED", "VEHICLE", id, "Vehicle " + v.registration + " updated");
        });
    }

    public void sendToWorkshop(long vehicleId, MaintenanceRecord.Kind kind, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("Say why the vehicle goes to the workshop");
        }
        Db.tx(() -> {
            Vehicle v = vehicles.lock(vehicleId);
            if (v.status == VehicleStatus.ON_TRIP) {
                throw new BusinessException(v.registration + " is on a trip; reassign the trip first");
            }
            if (maintenance.open(vehicleId).isPresent()) {
                throw new BusinessException(v.registration + " already has an open maintenance record");
            }
            VehicleStatus old = v.status;
            v.status = kind == MaintenanceRecord.Kind.BREAKDOWN ? VehicleStatus.BROKEN_DOWN : VehicleStatus.MAINTENANCE;
            vehicles.setStatus(v.id, v.status);
            MaintenanceRecord m = new MaintenanceRecord();
            m.vehicleId = vehicleId;
            m.kind = kind;
            m.reason = reason.trim();
            m.startedAt = clock.now();
            m.createdBy = Session.username();
            maintenance.insert(m);
            audit.record("VEHICLE_UNAVAILABLE", "VEHICLE", vehicleId, v.registration + " marked unavailable: " + reason.trim()
                + " (was " + old.label().toLowerCase() + ")");
        });
    }

    /** Called inside the breakdown transaction. */
    public void openBreakdownRecord(long vehicleId, String reason) {
        if (maintenance.open(vehicleId).isEmpty()) {
            MaintenanceRecord m = new MaintenanceRecord();
            m.vehicleId = vehicleId;
            m.kind = MaintenanceRecord.Kind.BREAKDOWN;
            m.reason = reason;
            m.startedAt = clock.now();
            m.createdBy = Session.username();
            maintenance.insert(m);
        }
    }

    public void returnToService(long vehicleId) {
        Db.tx(() -> {
            Vehicle v = vehicles.lock(vehicleId);
            if (v.status == VehicleStatus.ON_TRIP) {
                throw new BusinessException(v.registration + " is on a trip");
            }
            if (trips.liveForVehicle(vehicleId).isPresent()) {
                throw new BusinessException(v.registration + " still has an unfinished trip; reassign it first");
            }
            maintenance.open(vehicleId).ifPresent(r -> maintenance.close(r.id, clock.now()));
            vehicles.setStatus(vehicleId, VehicleStatus.AVAILABLE);
            audit.record("VEHICLE_AVAILABLE", "VEHICLE", vehicleId, v.registration + " returned to service");
        });
    }

    // ---------------------------------------------------------------- drivers

    public Driver createDriver(String fullName, String phone, String licenseNumber, LocalDate expiry, long warehouseId) {
        if (fullName.isBlank() || phone.isBlank() || licenseNumber.isBlank() || expiry == null) {
            throw new BusinessException("Name, phone, licence number and expiry are required");
        }
        String license = licenseNumber.trim().toUpperCase();
        return Db.tx(() -> {
            if (drivers.licenseExists(license)) {
                throw new BusinessException("A driver with licence " + license + " already exists");
            }
            Driver d = new Driver();
            d.fullName = fullName.trim();
            d.phone = phone.trim();
            d.licenseNumber = license;
            d.licenseExpiry = expiry;
            d.homeWarehouseId = warehouses.get(warehouseId).id;
            drivers.insert(d);
            audit.record("DRIVER_CREATED", "DRIVER", d.id, "Driver " + d.fullName + " added");
            return d;
        });
    }

    public void updateDriver(long id, String fullName, String phone, String licenseNumber, LocalDate expiry,
                             long warehouseId, DriverStatus status) {
        Db.tx(() -> {
            Driver d = drivers.lock(id);
            if (status == DriverStatus.ON_TRIP && d.status != DriverStatus.ON_TRIP) {
                throw new BusinessException("Drivers are put on trips by assigning them, not by editing");
            }
            if (d.status == DriverStatus.ON_TRIP && status != DriverStatus.ON_TRIP) {
                throw new BusinessException(d.fullName + " is on a trip; reassign the trip first");
            }
            d.fullName = fullName.trim();
            d.phone = phone.trim();
            d.licenseNumber = licenseNumber.trim().toUpperCase();
            d.licenseExpiry = expiry;
            d.homeWarehouseId = warehouses.get(warehouseId).id;
            d.status = status;
            drivers.update(d);
            audit.record("DRIVER_UPDATED", "DRIVER", id, "Driver " + d.fullName + " updated");
        });
    }

    /** "pb 10 gx 4471" or "PB10GX4471" become "PB 10 GX 4471". */
    public static String normaliseRegistration(String raw) {
        String compact = raw == null ? "" : raw.trim().toUpperCase().replaceAll("[^A-Z0-9]", "");
        Matcher m = REGISTRATION.matcher(compact);
        if (!m.matches()) {
            throw new BusinessException("Registration must look like PB 10 GX 4471");
        }
        return m.group(1) + " " + String.format("%02d", Integer.parseInt(m.group(2))) + " " + m.group(3) + " "
            + String.format("%04d", Integer.parseInt(m.group(4)));
    }
}
