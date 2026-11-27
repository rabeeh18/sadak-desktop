package com.sadak.desktop.service;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GeoPoint;
import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.DriverDao;
import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.dao.VehicleDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.DriverStatus;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.VehicleStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Ranks replacement trucks for a broken-down trip: free trucks big enough for the remaining load, each paired with
 * a free driver whose licence is valid (preferring one from the same warehouse), sorted by time to reach the site.
 */
public class RecommendationService {

    private static final double ROAD_FACTOR = 1.3;
    private static final double AVERAGE_KPH = 40;

    private final TripDao trips;
    private final VehicleDao vehicles;
    private final DriverDao drivers;
    private final ShipmentDao shipments;
    private final SimClock clock;

    public RecommendationService(TripDao trips, VehicleDao vehicles, DriverDao drivers, ShipmentDao shipments, SimClock clock) {
        this.trips = trips;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.shipments = shipments;
        this.clock = clock;
    }

    public record Candidate(long vehicleId, String registration, String vehicleType, int capacityKg,
                            long driverId, String driverName, double distanceKm, int reachMinutes,
                            String grid, List<String> reasons) {
    }

    public record Recommendation(int remainingWeightKg, String site, List<Candidate> candidates, List<String> excluded) {
    }

    public Recommendation forTrip(long tripId) {
        return Db.read(() -> {
            Trip trip = trips.get(tripId);
            GeoPoint site = trip.vehicle.lastPosition();
            int remaining = shipments.byTripAndStatuses(tripId, Set.of(ShipmentStatus.PLANNED, ShipmentStatus.OUT_FOR_DELIVERY))
                .stream().mapToInt(s -> s.weightKg).sum();
            LocalDate today = LocalDate.ofInstant(clock.now(), Fmt.ZONE);
            List<Driver> freeDrivers = drivers.byStatus(DriverStatus.AVAILABLE).stream().filter(d -> d.licenseValidOn(today)).toList();
            List<String> excluded = new ArrayList<>();
            List<Candidate> out = new ArrayList<>();
            for (Vehicle v : vehicles.byStatus(VehicleStatus.AVAILABLE)) {
                if (v.id == trip.vehicleId) {
                    continue;
                }
                if (v.capacityKg < remaining) {
                    excluded.add(v.registration + ": capacity " + v.capacityKg + " kg < " + remaining + " kg remaining");
                    continue;
                }
                Optional<Driver> driver = freeDrivers.stream()
                    .filter(d -> out.stream().noneMatch(c -> c.driverId() == d.id))
                    .min(Comparator.comparingInt((Driver d) -> d.homeWarehouseId == v.homeWarehouseId ? 0 : 1)
                        .thenComparing(d -> d.fullName));
                if (driver.isEmpty()) {
                    excluded.add(v.registration + ": no available driver with a valid licence");
                    continue;
                }
                double km = v.lastPosition().distanceTo(site) / 1000 * ROAD_FACTOR;
                int minutes = (int) Math.round(km / AVERAGE_KPH * 60);
                Driver d = driver.get();
                List<String> reasons = List.of(
                    String.format("About %.0f km away, roughly %d min to reach the site", km, minutes),
                    "Capacity " + v.capacityKg + " kg covers the remaining " + remaining + " kg",
                    d.fullName + (d.homeWarehouseId == v.homeWarehouseId ? " is based at the same warehouse" : " is available")
                        + "; licence valid to " + d.licenseExpiry);
                out.add(new Candidate(v.id, v.registration, v.type, v.capacityKg, d.id, d.fullName,
                    Math.round(km * 10) / 10.0, minutes, GridReference.of(v.lastPosition()), reasons));
            }
            out.sort(Comparator.comparingInt(Candidate::reachMinutes));
            return new Recommendation(remaining, GridReference.of(site), out.stream().limit(5).toList(), excluded);
        });
    }
}
