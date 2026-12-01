package com.sadak.desktop.live;

import com.sadak.desktop.core.GeoPoint;
import com.sadak.desktop.core.RouteLine;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.dao.VehicleDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.service.SettingsService;
import com.sadak.desktop.service.TripService;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Logger;

/**
 * Position fixes from trucks (from the simulator, and from the driver screen when a driver records a stop).
 * The latest fix per vehicle stays in memory for the screens; history is queued and written in batches
 * every few seconds, so the database is not hit once per truck per second.
 */
public class LocationIngestion {

    private static final Logger log = Logger.getLogger(LocationIngestion.class.getName());
    private static final double ON_ROUTE_M = 60;

    public record Fix(long vehicleId, GeoPoint position, double speedKph, double heading, Instant at) {
    }

    private final LiveFleet live;
    private final TripService tripService;
    private final SettingsService settings;
    private final VehicleDao vehicles;
    private final LogDao logDao;
    private final SimClock clock;
    private final Map<Long, Fix> latest = new ConcurrentHashMap<>();
    private final Map<Long, Instant> lastStored = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<LogDao.LocationRow> queue = new ConcurrentLinkedQueue<>();

    public LocationIngestion(LiveFleet live, TripService tripService, SettingsService settings, VehicleDao vehicles,
                             LogDao logDao, SimClock clock) {
        this.live = live;
        this.tripService = tripService;
        this.settings = settings;
        this.vehicles = vehicles;
        this.logDao = logDao;
        this.clock = clock;
    }

    public void ingest(long vehicleId, GeoPoint position, Double speedKph, Instant at) {
        Instant when = at != null ? at : clock.now();
        LiveTrip lt = live.forVehicle(vehicleId).orElse(null);
        double heading = 0;
        Long arrivalStopId = null;
        if (lt != null) {
            synchronized (lt) {
                GeoPoint previous = lt.position();
                RouteLine.Projection p = lt.route.project(position, lt.progress());
                if (p.offsetMeters() <= ON_ROUTE_M) {
                    heading = lt.route.locate(p.distanceAlong()).bearing();
                } else {
                    heading = previous != null && previous.distanceTo(position) > 15 ? previous.bearingTo(position) : lt.heading();
                }
                double speed = speedKph != null ? speedKph : estimateSpeed(lt, position, when);
                lt.applyFix(position, p.distanceAlong(), p.offsetMeters(), speed, heading, when);
                LiveTrip.OpenStop next = lt.nextStop();
                double radius = settings.getInt("tracking.geofence-m");
                if (next != null && next.status == StopStatus.PENDING && position.distanceTo(next.location) <= radius) {
                    arrivalStopId = next.stopId;
                }
            }
        }
        double speed = lt != null ? lt.speedKph() : (speedKph == null ? 0 : speedKph);
        latest.put(vehicleId, new Fix(vehicleId, position, speed, heading, when));
        int every = settings.getInt("tracking.persist-every-s");
        Instant stored = lastStored.get(vehicleId);
        if (stored == null || Duration.between(stored, when).toSeconds() >= every) {
            lastStored.put(vehicleId, when);
            queue.add(new LogDao.LocationRow(vehicleId, lt != null ? lt.tripId : null, when, position.lat(), position.lng(), (float) speed));
        }
        if (arrivalStopId != null) {
            try {
                tripService.arrive(lt.tripId, arrivalStopId);
            } catch (RuntimeException e) {
                log.fine("Arrival for trip " + lt.tripId + " not recorded: " + e.getMessage());
            }
        }
    }

    private static double estimateSpeed(LiveTrip lt, GeoPoint position, Instant at) {
        if (lt.position() == null || lt.lastFixAt() == null) {
            return 0;
        }
        double seconds = Duration.between(lt.lastFixAt(), at).toMillis() / 1000.0;
        return seconds <= 0 ? lt.speedKph() : lt.position().distanceTo(position) / seconds * 3.6;
    }

    /** Batched write: queued history rows, plus each vehicle's latest position. Runs every 5 seconds. */
    public void flush() {
        List<LogDao.LocationRow> batch = new ArrayList<>();
        LogDao.LocationRow next;
        while ((next = queue.poll()) != null) {
            batch.add(next);
        }
        List<Fix> fixes = List.copyOf(latest.values());
        if (batch.isEmpty() && fixes.isEmpty()) {
            return;
        }
        Db.tx(() -> {
            logDao.locations(batch);
            for (Fix f : fixes) {
                vehicles.recordPosition(f.vehicleId(), f.position().lat(), f.position().lng(), f.at());
            }
        });
    }

    /** Location history older than the retention setting is deleted. */
    public void applyRetention() {
        int days = settings.getInt("tracking.retention-days");
        int removed = Db.tx(() -> logDao.deleteLocationsBefore(clock.now().minus(Duration.ofDays(days))));
        if (removed > 0) {
            log.info("Retention removed " + removed + " location rows older than " + days + " days");
        }
    }

    public void forgetAll() {
        latest.clear();
        lastStored.clear();
        queue.clear();
    }

    public Map<Long, Fix> latestFixes() {
        return latest;
    }
}
