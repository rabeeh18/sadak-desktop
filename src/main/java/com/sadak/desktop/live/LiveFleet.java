package com.sadak.desktop.live;

import com.sadak.desktop.core.GeoPoint;
import com.sadak.desktop.core.RouteLine;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.RouteVersion;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.VehicleStatus;
import com.sadak.desktop.service.Events;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/** Every trip on the road, kept in memory for the simulation, ETAs and the map. */
public class LiveFleet {

    private static final Logger log = Logger.getLogger(LiveFleet.class.getName());

    private final TripDao trips;
    private final SimClock clock;
    private final Map<Long, LiveTrip> byTrip = new ConcurrentHashMap<>();
    private final Map<Long, Long> tripByVehicle = new ConcurrentHashMap<>();

    public LiveFleet(TripDao trips, SimClock clock) {
        this.trips = trips;
        this.clock = clock;
        Events.on(Events.RouteActivated.class, e -> refresh(e.tripId()));
        Events.on(Events.TripEnded.class, e -> {
            LiveTrip removed = byTrip.remove(e.tripId());
            if (removed != null) {
                tripByVehicle.remove(removed.vehicleId, removed.tripId);
            }
        });
        Events.on(Events.StopArrived.class, e -> find(e.tripId()).ifPresent(lt -> {
            synchronized (lt) {
                lt.markArrived(e.stopId(), clock.now());
            }
        }));
        Events.on(Events.StopCompleted.class, e -> find(e.tripId()).ifPresent(lt -> {
            synchronized (lt) {
                lt.markDone(e.stopId(), clock.now());
            }
        }));
        Events.on(Events.StopFailed.class, e -> find(e.tripId()).ifPresent(lt -> {
            synchronized (lt) {
                lt.markDone(e.stopId(), clock.now());
            }
        }));
        Events.on(Events.VehicleBrokeDown.class, e -> find(e.tripId()).ifPresent(lt -> {
            synchronized (lt) {
                lt.setBrokenDown(true);
            }
        }));
    }

    public void forgetAll() {
        byTrip.clear();
        tripByVehicle.clear();
    }

    public void loadAll() {
        Db.read(() -> {
            for (Trip t : trips.byStatuses(List.of(TripStatus.IN_PROGRESS))) {
                load(t);
            }
            return null;
        });
        log.info("Live fleet loaded with " + byTrip.size() + " trips on the road");
    }

    public void refresh(long tripId) {
        Db.read(() -> {
            trips.find(tripId).map(trips::withResources).ifPresent(this::load);
            return null;
        });
    }

    private void load(Trip trip) {
        if (trip.status != TripStatus.IN_PROGRESS) {
            return;
        }
        Optional<RouteVersion> active = trips.activeRoute(trip.id);
        if (active.isEmpty()) {
            log.warning("Trip " + trip.code + " has no active route; not tracked");
            return;
        }
        RouteVersion rv = active.get();
        RouteLine line = RouteLine.fromEncoded(rv.geometry);
        List<Integer> legDistances = rv.legDistances();
        List<Integer> legDurations = rv.legDurations();
        Vehicle vehicle = trip.vehicle;
        LiveTrip previous = byTrip.get(trip.id);
        LiveTrip probe = new LiveTrip(trip.id, trip.code, vehicle.id, vehicle.registration, trip.driver.fullName, rv.versionNo,
            line, legDistances, legDurations, List.of(), vehicle.simulated, trip.autoCompleteStops, trip.delayAdjustMin, false);
        List<LiveTrip.OpenStop> open = new ArrayList<>();
        for (TripStop s : trip.stops) {
            if (s.status.isDone() || s.routeVersionNo != rv.versionNo) {
                continue;
            }
            open.add(new LiveTrip.OpenStop(s.id, s.seq, s.name, s.kind, s.location(), probe.legEndDistance(s.legIndex),
                s.serviceMin, s.plannedArrival, s.status, s.status == StopStatus.ARRIVED ? s.actualArrival : null));
        }
        LiveTrip lt = new LiveTrip(trip.id, trip.code, vehicle.id, vehicle.registration, trip.driver.fullName, rv.versionNo,
            line, legDistances, legDurations, open, vehicle.simulated, trip.autoCompleteStops, trip.delayAdjustMin,
            vehicle.status == VehicleStatus.BROKEN_DOWN);
        if (previous != null && previous.routeVersionNo == rv.versionNo && previous.position() != null) {
            synchronized (previous) {
                lt.seedPosition(previous.position(), previous.progress(), previous.lastFixAt());
            }
        } else {
            GeoPoint last = vehicle.lastPosition();
            var projection = line.project(last, 0);
            double progress = rv.versionNo == 1 && trip.actualStart != null
                && vehicle.lastSeenAt != null && vehicle.lastSeenAt.isAfter(trip.actualStart)
                ? projection.distanceAlong() : 0;
            GeoPoint seed = progress == 0 ? line.pointAt(0) : last;
            lt.seedPosition(seed, progress, vehicle.lastSeenAt != null ? vehicle.lastSeenAt : clock.now());
        }
        if (previous != null && previous.vehicleId != vehicle.id) {
            tripByVehicle.remove(previous.vehicleId, trip.id);
        }
        byTrip.put(trip.id, lt);
        tripByVehicle.put(vehicle.id, trip.id);
    }

    public Optional<LiveTrip> find(long tripId) {
        return Optional.ofNullable(byTrip.get(tripId));
    }

    public Optional<LiveTrip> forVehicle(long vehicleId) {
        Long tripId = tripByVehicle.get(vehicleId);
        return tripId == null ? Optional.empty() : find(tripId);
    }

    public Collection<LiveTrip> all() {
        return byTrip.values();
    }
}
