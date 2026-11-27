package com.sadak.desktop.model;

import com.sadak.desktop.core.BusinessException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * One run of a truck from a warehouse. The trip holds the current vehicle and driver;
 * trip_assignments keeps every change. {@code version} is the optimistic lock.
 */
public class Trip {

    public long id;
    public String code;
    public long warehouseId;
    public long vehicleId;
    public long driverId;
    public TripStatus status = TripStatus.PLANNED;
    public Instant plannedStart;
    public Instant plannedEnd;
    public Instant actualStart;
    public Instant actualEnd;
    public int totalWeightKg;
    public int delayAdjustMin;
    public boolean autoCompleteStops = true;
    public int riskScore;
    public RiskBand riskBand = RiskBand.LOW;
    public String riskReasons;
    public Instant riskEvaluatedAt;
    public String createdBy;
    public Instant createdAt;
    public int version;

    /** Loaded on demand by the DAO. */
    public Warehouse warehouse;
    public Vehicle vehicle;
    public Driver driver;
    public List<TripStop> stops = new ArrayList<>();

    public void start(Instant at) {
        if (status != TripStatus.PLANNED) {
            throw new BusinessException("Trip " + code + " is " + status.label().toLowerCase() + " and cannot be started");
        }
        status = TripStatus.IN_PROGRESS;
        actualStart = at;
    }

    public void complete(Instant at) {
        if (status != TripStatus.IN_PROGRESS) {
            throw new BusinessException("Trip " + code + " is not in progress");
        }
        status = TripStatus.COMPLETED;
        actualEnd = at;
    }

    public void cancel(Instant at) {
        if (!status.isLive()) {
            throw new BusinessException("Trip " + code + " is already " + status.label().toLowerCase());
        }
        status = TripStatus.CANCELLED;
        actualEnd = at;
    }

    public void applyRisk(int score, RiskBand band, String reasons, Instant at) {
        riskScore = score;
        riskBand = band;
        riskReasons = reasons;
        riskEvaluatedAt = at;
    }

    public Optional<TripStop> nextOpenStop() {
        return stops.stream().filter(s -> !s.status.isDone()).findFirst();
    }

    public long completedStopCount() {
        return stops.stream().filter(s -> s.status.isDone()).count();
    }

    public boolean allStopsDone() {
        return stops.stream().allMatch(s -> s.status.isDone());
    }

    public int progressPercent() {
        return stops.isEmpty() ? 0 : (int) Math.round(100.0 * completedStopCount() / stops.size());
    }

    public TripStop stop(long stopId) {
        return stops.stream().filter(s -> s.id == stopId).findFirst()
            .orElseThrow(() -> new BusinessException("Stop " + stopId + " is not on " + code));
    }

    /** "Ludhiana → Moga": the city and the town of the last stop. */
    public String routeName() {
        String last = stops.isEmpty() ? "—" : stops.get(stops.size() - 1).name.replaceAll(" — .*", "");
        return (warehouse == null ? "" : warehouse.city) + " → " + last;
    }
}
