package com.sadak.desktop.service;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GeoPoint;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.DriverDao;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.dao.VehicleDao;
import com.sadak.desktop.dao.WarehouseDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.DriverStatus;
import com.sadak.desktop.model.RouteVersion;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.VehicleStatus;
import com.sadak.desktop.model.Warehouse;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Trip planning and everything that happens on the road. Each public method is one transaction; vehicles,
 * drivers and the trip are row-locked (SELECT ... FOR UPDATE) before they are changed.
 */
public class TripService {

    public static final int TRANSFER_SERVICE_MIN = 20;

    private final TripDao trips;
    private final ShipmentDao shipments;
    private final VehicleDao vehicles;
    private final DriverDao drivers;
    private final WarehouseDao warehouses;
    private final FleetService fleet;
    private final RoutingService routing;
    private final LogDao log;
    private final Audit audit;
    private final SimClock clock;

    public TripService(TripDao trips, ShipmentDao shipments, VehicleDao vehicles, DriverDao drivers, WarehouseDao warehouses,
                       FleetService fleet, RoutingService routing, LogDao log, Audit audit, SimClock clock) {
        this.trips = trips;
        this.shipments = shipments;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.warehouses = warehouses;
        this.fleet = fleet;
        this.routing = routing;
        this.log = log;
        this.audit = audit;
        this.clock = clock;
    }

    public record PlanRequest(long warehouseId, Collection<Long> shipmentIds, long vehicleId, long driverId,
                              Instant plannedStart, boolean autoCompleteStops) {
    }

    // ---------------------------------------------------------------- planning

    public Trip plan(PlanRequest req) {
        if (req.shipmentIds() == null || req.shipmentIds().isEmpty()) {
            throw new BusinessException("Select at least one shipment");
        }
        return Db.tx(() -> {
            Warehouse warehouse = warehouses.get(req.warehouseId());
            Vehicle vehicle = vehicles.lock(req.vehicleId());
            Driver driver = drivers.lock(req.driverId());
            checkAllocatable(vehicle, driver, req.plannedStart());
            List<Shipment> selected = shipments.byIds(req.shipmentIds());
            if (selected.size() != req.shipmentIds().size()) {
                throw new BusinessException("Some selected shipments no longer exist");
            }
            for (Shipment s : selected) {
                if (s.status != ShipmentStatus.CREATED) {
                    throw new BusinessException("Shipment " + s.trackingNo + " is " + s.status.label().toLowerCase());
                }
                if (s.originWarehouseId != warehouse.id) {
                    throw new BusinessException("Shipment " + s.trackingNo + " ships from another warehouse");
                }
            }
            int weight = selected.stream().mapToInt(s -> s.weightKg).sum();
            if (weight > vehicle.capacityKg) {
                throw new BusinessException("Load " + weight + " kg exceeds " + vehicle.registration
                    + " capacity of " + vehicle.capacityKg + " kg");
            }
            Instant now = clock.now();
            Trip trip = new Trip();
            trip.code = trips.nextCode();
            trip.warehouseId = warehouse.id;
            trip.vehicleId = vehicle.id;
            trip.driverId = driver.id;
            trip.plannedStart = req.plannedStart() != null ? req.plannedStart() : now;
            trip.createdBy = Session.username();
            trip.createdAt = now;
            trip.totalWeightKg = weight;
            trip.autoCompleteStops = req.autoCompleteStops();
            trips.insert(trip);

            List<List<Shipment>> ordered = orderNearestFirst(warehouse.location(), groupByDestination(selected).values());
            int seq = 1;
            for (List<Shipment> group : ordered) {
                Shipment first = group.get(0);
                TripStop stop = new TripStop(TripStop.Kind.DELIVERY, first.destName, first.destAddress, first.destination(),
                    8 + 2 * group.size());
                stop.tripId = trip.id;
                stop.seq = seq++;
                trips.insertStop(stop);
                trip.stops.add(stop);
            }
            List<GeoPoint> waypoints = new ArrayList<>();
            waypoints.add(warehouse.location());
            trip.stops.forEach(s -> waypoints.add(s.location()));
            RoutingService.RoutePlan plan = routing.route(waypoints);
            RouteVersion route = newRoute(trip.id, 1, plan, "Initial plan", now);
            trips.insertRoute(route);
            applySchedule(trip, route, trip.plannedStart, trip.stops);
            trips.update(trip);

            for (int i = 0; i < ordered.size(); i++) {
                TripStop stop = trip.stops.get(i);
                for (Shipment s : ordered.get(i)) {
                    ShipmentStatus old = s.transition(ShipmentStatus.PLANNED);
                    s.tripId = trip.id;
                    s.stopId = stop.id;
                    shipments.update(s);
                    audit.status(LogDao.SHIPMENT, s.id, old, ShipmentStatus.PLANNED, "Planned on " + trip.code);
                }
            }
            reserve(vehicle, driver);
            trips.insertAssignment(trip.id, vehicle.id, driver.id, "Initial assignment", Session.username(), now);
            audit.status(LogDao.TRIP, trip.id, null, TripStatus.PLANNED, "Planned");
            audit.record("TRIP_PLANNED", "TRIP", trip.id, trip.code + " planned: " + trip.stops.size() + " stops, "
                + weight + " kg on " + vehicle.registration + (plan.estimated() ? " (estimated route)" : ""));
            Events.publish(new Events.TripChanged(trip.id));
            return trip;
        });
    }

    private void checkAllocatable(Vehicle vehicle, Driver driver, Instant when) {
        if (vehicle.status != VehicleStatus.AVAILABLE) {
            throw new BusinessException(vehicle.registration + " is " + vehicle.status.label().toLowerCase());
        }
        if (driver.status != DriverStatus.AVAILABLE) {
            throw new BusinessException(driver.fullName + " is " + driver.status.label().toLowerCase());
        }
        LocalDate day = LocalDate.ofInstant(when != null ? when : clock.now(), Fmt.ZONE);
        if (!driver.licenseValidOn(day)) {
            throw new BusinessException(driver.fullName + "'s licence expired on " + driver.licenseExpiry);
        }
    }

    private void reserve(Vehicle vehicle, Driver driver) {
        vehicles.setStatus(vehicle.id, VehicleStatus.ON_TRIP);
        drivers.setStatus(driver.id, DriverStatus.ON_TRIP);
        vehicle.status = VehicleStatus.ON_TRIP;
        driver.status = DriverStatus.ON_TRIP;
    }

    private void release(long vehicleId, long driverId) {
        Vehicle v = vehicles.lock(vehicleId);
        if (v.status == VehicleStatus.ON_TRIP) {
            vehicles.setStatus(vehicleId, VehicleStatus.AVAILABLE);
        }
        Driver d = drivers.lock(driverId);
        if (d.status == DriverStatus.ON_TRIP) {
            drivers.setStatus(driverId, DriverStatus.AVAILABLE);
        }
    }

    /** Parcels for the same address share one stop. */
    private static Map<String, List<Shipment>> groupByDestination(List<Shipment> list) {
        Map<String, List<Shipment>> groups = new LinkedHashMap<>();
        for (Shipment s : list) {
            String key = String.format(Locale.ROOT, "%.4f,%.4f", s.destLat, s.destLng);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(s);
        }
        return groups;
    }

    /** Nearest neighbour from the warehouse: always drive to the closest remaining stop next. */
    static List<List<Shipment>> orderNearestFirst(GeoPoint origin, Collection<List<Shipment>> groups) {
        List<List<Shipment>> remaining = new ArrayList<>(groups);
        List<List<Shipment>> ordered = new ArrayList<>();
        GeoPoint current = origin;
        while (!remaining.isEmpty()) {
            GeoPoint from = current;
            List<Shipment> next = remaining.stream()
                .min(Comparator.comparingDouble(g -> from.distanceTo(g.get(0).destination())))
                .orElseThrow();
            remaining.remove(next);
            ordered.add(next);
            current = next.get(0).destination();
        }
        return ordered;
    }

    private RouteVersion newRoute(long tripId, int versionNo, RoutingService.RoutePlan plan, String reason, Instant at) {
        RouteVersion r = new RouteVersion();
        r.tripId = tripId;
        r.versionNo = versionNo;
        r.geometry = plan.encodedGeometry();
        r.distanceM = plan.distanceM();
        r.durationS = plan.durationS();
        r.legDistancesM = RouteVersion.join(plan.legDistancesM());
        r.legDurationsS = RouteVersion.join(plan.legDurationsS());
        r.estimated = plan.estimated();
        r.reason = reason;
        r.createdBy = Session.username();
        r.createdAt = at;
        return r;
    }

    /** Planned arrival and ETA for each stop: leg drive time plus the service time at every stop before it. */
    private void applySchedule(Trip trip, RouteVersion route, Instant departure, List<TripStop> routeStops) {
        List<Integer> legDurations = route.legDurations();
        Instant t = departure;
        for (int i = 0; i < routeStops.size(); i++) {
            TripStop stop = routeStops.get(i);
            t = t.plusSeconds(legDurations.get(i));
            if (stop.plannedArrival == null) {
                stop.plannedArrival = t;
            }
            stop.eta = t;
            stop.routeVersionNo = route.versionNo;
            stop.legIndex = i;
            trips.updateStop(stop);
            t = t.plus(Duration.ofMinutes(stop.serviceMin));
        }
        if (trip.plannedEnd == null || route.versionNo == 1) {
            trip.plannedEnd = t;
        }
    }

    // ---------------------------------------------------------------- on the road

    public void start(long tripId) {
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            trip.start(clock.now());
            trips.update(trip);
            for (Shipment s : shipments.byTrip(tripId)) {
                if (s.status == ShipmentStatus.PLANNED) {
                    s.transition(ShipmentStatus.OUT_FOR_DELIVERY);
                    shipments.update(s);
                    audit.status(LogDao.SHIPMENT, s.id, ShipmentStatus.PLANNED, ShipmentStatus.OUT_FOR_DELIVERY, "Departed on " + trip.code);
                }
            }
            audit.status(LogDao.TRIP, tripId, TripStatus.PLANNED, TripStatus.IN_PROGRESS, "Started");
            audit.record("TRIP_STARTED", "TRIP", tripId, trip.code + " started from " + trip.warehouse.name);
            Events.publish(new Events.RouteActivated(tripId));
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    public void arrive(long tripId, long stopId) {
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            requireInProgress(trip);
            TripStop stop = trip.stop(stopId);
            if (stop.status != StopStatus.PENDING) {
                return; // geofence and driver may both report an arrival; the first one wins
            }
            stop.arrive(clock.now());
            trips.updateStop(stop);
            audit.status(LogDao.STOP, stopId, StopStatus.PENDING, StopStatus.ARRIVED, null);
            Events.publish(new Events.StopArrived(tripId, stopId));
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    public void completeStop(long tripId, long stopId, String recipientName, String note, GeoPoint position) {
        if (recipientName == null || recipientName.isBlank()) {
            throw new BusinessException("Enter the name of the person who received the delivery");
        }
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            requireInProgress(trip);
            TripStop stop = trip.stop(stopId);
            Instant now = clock.now();
            StopStatus old = stop.status;
            stop.finish(StopStatus.COMPLETED, now);
            trips.updateStop(stop);
            trips.insertProof(stopId, recipientName.trim(), blankToNull(note),
                position == null ? null : position.lat(), position == null ? null : position.lng(), Session.username(), now);
            for (Shipment s : shipments.byStop(stopId)) {
                if (s.status == ShipmentStatus.OUT_FOR_DELIVERY) {
                    s.markDelivered(now);
                    shipments.update(s);
                    audit.status(LogDao.SHIPMENT, s.id, ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED,
                        "Received by " + recipientName.trim());
                    if (s.deliveredAt.isAfter(s.deadline)) {
                        log.breach(s.id, tripId, s.deadline, s.deliveredAt,
                            (int) Duration.between(s.deadline, s.deliveredAt).toMinutes(), "LATE_DELIVERY");
                    }
                }
            }
            audit.status(LogDao.STOP, stopId, old, StopStatus.COMPLETED, null);
            if (stop.kind == TripStop.Kind.DELIVERY) {
                audit.record("DELIVERY_COMPLETED", "STOP", stopId, trip.code + " stop " + stop.seq + " delivered at " + stop.name);
            }
            Events.publish(new Events.StopCompleted(tripId, stopId));
            finishIfDone(trip, now);
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    public void completeTransfer(long tripId, long stopId) {
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            requireInProgress(trip);
            TripStop stop = trip.stop(stopId);
            if (stop.kind != TripStop.Kind.TRANSFER) {
                throw new BusinessException("Stop " + stop.seq + " is not a transfer stop");
            }
            StopStatus old = stop.status;
            stop.finish(StopStatus.COMPLETED, clock.now());
            trips.updateStop(stop);
            audit.status(LogDao.STOP, stopId, old, StopStatus.COMPLETED, "Cargo transferred");
            Events.publish(new Events.StopCompleted(tripId, stopId));
            finishIfDone(trip, clock.now());
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    public void failStop(long tripId, long stopId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("Give a reason for the failed delivery");
        }
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            requireInProgress(trip);
            TripStop stop = trip.stop(stopId);
            Instant now = clock.now();
            StopStatus old = stop.status;
            stop.finish(StopStatus.FAILED, now);
            trips.updateStop(stop);
            for (Shipment s : shipments.byStop(stopId)) {
                if (s.status == ShipmentStatus.OUT_FOR_DELIVERY) {
                    s.markFailed(reason.trim());
                    shipments.update(s);
                    audit.status(LogDao.SHIPMENT, s.id, ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.FAILED, reason.trim());
                    log.breach(s.id, tripId, s.deadline, now, (int) Math.max(0, Duration.between(s.deadline, now).toMinutes()), "FAILED");
                }
            }
            audit.status(LogDao.STOP, stopId, old, StopStatus.FAILED, reason.trim());
            audit.record("DELIVERY_FAILED", "STOP", stopId, trip.code + " stop " + stop.seq + " failed: " + reason.trim());
            Events.publish(new Events.StopFailed(tripId, stopId, reason.trim()));
            finishIfDone(trip, now);
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    private void finishIfDone(Trip trip, Instant now) {
        if (!trip.allStopsDone()) {
            return;
        }
        trip.complete(now);
        trips.update(trip);
        release(trip.vehicleId, trip.driverId);
        audit.status(LogDao.TRIP, trip.id, TripStatus.IN_PROGRESS, TripStatus.COMPLETED, "All stops done");
        audit.record("TRIP_COMPLETED", "TRIP", trip.id, trip.code + " completed");
        Events.publish(new Events.TripEnded(trip.id));
    }

    public void reportBreakdown(long tripId, String note) {
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            requireInProgress(trip);
            Vehicle vehicle = vehicles.lock(trip.vehicleId);
            if (vehicle.status == VehicleStatus.BROKEN_DOWN) {
                return;
            }
            vehicles.setStatus(vehicle.id, VehicleStatus.BROKEN_DOWN);
            String reason = note == null || note.isBlank() ? "Breakdown reported during " + trip.code : note.trim();
            fleet.openBreakdownRecord(vehicle.id, reason);
            audit.record("VEHICLE_BROKE_DOWN", "VEHICLE", vehicle.id, vehicle.registration + " broke down on " + trip.code);
            Events.publish(new Events.VehicleBrokeDown(tripId, vehicle.id, reason));
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    public void adjustDelay(long tripId, int minutes, String note) {
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            if (!trip.status.isLive()) {
                throw new BusinessException(trip.code + " is no longer live");
            }
            trip.delayAdjustMin = Math.max(-120, Math.min(600, minutes));
            trips.update(trip);
            audit.record("ETA_ADJUSTED", "TRIP", tripId, trip.code + " ETA adjusted by " + minutes + " min"
                + (note == null || note.isBlank() ? "" : ": " + note.trim()));
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    /**
     * Moves the trip to another vehicle and/or driver in a single transaction: statuses, the trip row, the
     * assignment history and, for a truck on the road, a new route that first goes to the breakdown site to
     * pick up the cargo. Either all of it happens or none of it does.
     */
    public void reassign(long tripId, long newVehicleId, long newDriverId, String reason) {
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            if (!trip.status.isLive()) {
                throw new BusinessException(trip.code + " is no longer live");
            }
            Vehicle oldVehicle = vehicles.lock(trip.vehicleId);
            Driver oldDriver = drivers.lock(trip.driverId);
            boolean sameVehicle = oldVehicle.id == newVehicleId;
            boolean sameDriver = oldDriver.id == newDriverId;
            if (sameVehicle && sameDriver) {
                throw new BusinessException("Choose a different vehicle or driver");
            }
            Vehicle newVehicle = sameVehicle ? oldVehicle : vehicles.lock(newVehicleId);
            Driver newDriver = sameDriver ? oldDriver : drivers.lock(newDriverId);
            if (!sameVehicle && newVehicle.status != VehicleStatus.AVAILABLE) {
                throw new BusinessException(newVehicle.registration + " is " + newVehicle.status.label().toLowerCase());
            }
            if (!sameDriver) {
                if (newDriver.status != DriverStatus.AVAILABLE) {
                    throw new BusinessException(newDriver.fullName + " is " + newDriver.status.label().toLowerCase());
                }
                if (!newDriver.licenseValidOn(LocalDate.ofInstant(clock.now(), Fmt.ZONE))) {
                    throw new BusinessException(newDriver.fullName + "'s licence has expired");
                }
            }
            int remainingWeight = shipments.byTripAndStatuses(tripId, Set.of(ShipmentStatus.PLANNED, ShipmentStatus.OUT_FOR_DELIVERY))
                .stream().mapToInt(s -> s.weightKg).sum();
            if (remainingWeight > newVehicle.capacityKg) {
                throw new BusinessException("Remaining load " + remainingWeight + " kg exceeds " + newVehicle.registration
                    + " capacity of " + newVehicle.capacityKg + " kg");
            }
            Instant now = clock.now();
            String why = reason == null || reason.isBlank() ? "Reassigned by dispatcher" : reason.trim();
            boolean brokenDown = oldVehicle.status == VehicleStatus.BROKEN_DOWN;
            boolean inProgress = trip.status == TripStatus.IN_PROGRESS;
            GeoPoint breakdownSite = oldVehicle.lastPosition();
            if (!sameVehicle && oldVehicle.status == VehicleStatus.ON_TRIP) {
                vehicles.setStatus(oldVehicle.id, VehicleStatus.AVAILABLE);
            }
            if (!sameDriver) {
                drivers.setStatus(oldDriver.id, DriverStatus.AVAILABLE);
            }
            trip.vehicleId = newVehicle.id;
            trip.driverId = newDriver.id;
            trips.update(trip);
            reserve(newVehicle, newDriver);
            trips.insertAssignment(tripId, newVehicle.id, newDriver.id, why, Session.username(), now);
            audit.record("TRIP_REASSIGNED", "TRIP", tripId, trip.code + " reassigned to " + newVehicle.registration
                + " / " + newDriver.fullName + ": " + why);
            if (inProgress && !sameVehicle) {
                rebuildRoute(trip, newVehicle.lastPosition(), brokenDown ? breakdownSite : null, "Reassigned: " + why);
            } else if (!inProgress && !sameVehicle) {
                Warehouse w = warehouses.get(trip.warehouseId);
                vehicles.recordPosition(newVehicle.id, w.lat, w.lng, now);
            }
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    public void recalculateRoute(long tripId, String reason) {
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            requireInProgress(trip);
            rebuildRoute(trip, trip.vehicle.lastPosition(), null,
                reason == null || reason.isBlank() ? "Recalculated from current position" : reason.trim());
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    private void rebuildRoute(Trip trip, GeoPoint origin, GeoPoint transferSite, String reason) {
        Instant now = clock.now();
        List<TripStop> open = new ArrayList<>(trip.stops.stream().filter(s -> !s.status.isDone()).toList());
        List<TripStop> staleTransfers = open.stream().filter(s -> s.kind == TripStop.Kind.TRANSFER).toList();
        open.removeAll(staleTransfers);
        for (TripStop s : staleTransfers) {
            s.finish(StopStatus.SKIPPED, now);
            trips.updateStop(s);
        }
        if (transferSite != null) {
            open.forEach(TripStop::resetArrival);
            int firstOpenSeq = open.isEmpty() ? trip.stops.size() + 1 : open.get(0).seq;
            // Make room for the transfer stop: shift the open stops up by one, via a temporary offset so the
            // unique (trip_id, seq) key never sees two stops with the same number.
            for (TripStop s : open) {
                s.seq += 10_000;
                trips.updateStop(s);
            }
            for (TripStop s : open) {
                s.seq = s.seq - 10_000 + 1;
                trips.updateStop(s);
            }
            TripStop transfer = new TripStop(TripStop.Kind.TRANSFER, "Cargo transfer",
                "Breakdown site of " + trip.code, transferSite, TRANSFER_SERVICE_MIN);
            transfer.tripId = trip.id;
            transfer.seq = firstOpenSeq;
            trips.insertStop(transfer);
            trip.stops.add(transfer);
            trip.stops.sort(Comparator.comparingInt(s -> s.seq));
            open.add(0, transfer);
        }
        if (open.isEmpty()) {
            return;
        }
        List<GeoPoint> waypoints = new ArrayList<>();
        waypoints.add(origin);
        open.forEach(s -> waypoints.add(s.location()));
        RoutingService.RoutePlan plan = routing.route(waypoints);
        RouteVersion current = trips.activeRoute(trip.id).orElse(null);
        int nextNo = 1;
        if (current != null) {
            trips.deactivateRoute(current.id);
            nextNo = current.versionNo + 1;
        }
        RouteVersion next = newRoute(trip.id, nextNo, plan, reason, now);
        trips.insertRoute(next);
        applySchedule(trip, next, now, open);
        audit.record("ROUTE_CHANGED", "TRIP", trip.id, trip.code + " route v" + nextNo + ": " + reason);
        Events.publish(new Events.RouteActivated(trip.id));
    }

    public void cancel(long tripId, String reason) {
        Db.tx(() -> {
            Trip trip = trips.lock(tripId);
            Instant now = clock.now();
            TripStatus old = trip.status;
            trip.cancel(now);
            trips.update(trip);
            for (TripStop s : trip.stops) {
                if (!s.status.isDone()) {
                    s.finish(StopStatus.SKIPPED, now);
                    trips.updateStop(s);
                }
            }
            for (Shipment s : shipments.byTrip(tripId)) {
                if (s.status == ShipmentStatus.PLANNED || s.status == ShipmentStatus.OUT_FOR_DELIVERY) {
                    ShipmentStatus prev = s.status;
                    if (prev == ShipmentStatus.OUT_FOR_DELIVERY) {
                        s.transition(ShipmentStatus.PLANNED);
                    }
                    s.transition(ShipmentStatus.CREATED);
                    s.tripId = null;
                    s.stopId = null;
                    shipments.update(s);
                    audit.status(LogDao.SHIPMENT, s.id, prev, ShipmentStatus.CREATED, "Trip " + trip.code + " cancelled");
                }
            }
            release(trip.vehicleId, trip.driverId);
            audit.status(LogDao.TRIP, tripId, old, TripStatus.CANCELLED, reason);
            audit.record("TRIP_CANCELLED", "TRIP", tripId, trip.code + " cancelled" + (reason == null || reason.isBlank() ? "" : ": " + reason));
            Events.publish(new Events.TripEnded(tripId));
            Events.publish(new Events.TripChanged(tripId));
        });
    }

    public Trip get(long tripId) {
        return Db.read(() -> trips.get(tripId));
    }

    private static void requireInProgress(Trip trip) {
        if (trip.status != TripStatus.IN_PROGRESS) {
            throw new BusinessException(trip.code + " is " + trip.status.label().toLowerCase());
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
