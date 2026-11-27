package com.sadak.desktop.live;

import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.IncidentType;
import com.sadak.desktop.model.RiskBand;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.service.IncidentService;
import com.sadak.desktop.service.SettingsService;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Every four seconds: recompute ETAs, run the rules, give each trip its light, open or update incidents for
 * problems that need a person, and close the ones whose problem went away.
 */
public class MonitoringService {

    private static final Logger log = Logger.getLogger(MonitoringService.class.getName());
    private static final Duration REDETECT_EVERY = Duration.ofSeconds(60);

    private final LiveFleet live;
    private final TripDao trips;
    private final ShipmentDao shipments;
    private final LogDao logDao;
    private final EtaCalculator etaCalculator;
    private final RiskEngine riskEngine;
    private final IncidentService incidents;
    private final SettingsService settings;
    private final SimClock clock;
    private Function<Long, String> scenarioOf = id -> "NORMAL";

    private final Map<Long, TripSummary> latest = new ConcurrentHashMap<>();
    private final Map<String, Instant> activeConditions = new ConcurrentHashMap<>();
    private final Map<String, RiskBand> conditionSeverity = new ConcurrentHashMap<>();
    private final Map<Long, Instant> notDeparted = new ConcurrentHashMap<>();

    public MonitoringService(LiveFleet live, TripDao trips, ShipmentDao shipments, LogDao logDao, EtaCalculator etaCalculator,
                             RiskEngine riskEngine, IncidentService incidents, SettingsService settings, SimClock clock) {
        this.live = live;
        this.trips = trips;
        this.shipments = shipments;
        this.logDao = logDao;
        this.etaCalculator = etaCalculator;
        this.riskEngine = riskEngine;
        this.incidents = incidents;
        this.settings = settings;
        this.clock = clock;
    }

    public void useScenarios(Function<Long, String> scenarioOf) {
        this.scenarioOf = scenarioOf;
    }

    public void forgetAll() {
        latest.clear();
        activeConditions.clear();
        conditionSeverity.clear();
        notDeparted.clear();
    }

    private record Outcome(TripSummary summary, RiskAssessment assessment, String tripCode) {
    }

    public void cycle() {
        Instant now = clock.now();
        Set<Long> seen = new HashSet<>();
        for (LiveTrip lt : live.all()) {
            try {
                Outcome outcome = Db.newTx(() -> evaluate(lt, now));
                if (outcome != null) {
                    latest.put(lt.tripId, outcome.summary());
                    seen.add(lt.tripId);
                    raiseIncidents(lt, outcome, now);
                }
            } catch (RuntimeException e) {
                log.warning("Monitoring failed for " + lt.tripCode + ": " + e);
            }
        }
        try {
            checkDepartures(now);
        } catch (RuntimeException e) {
            log.warning("Departure check failed: " + e);
        }
        latest.keySet().removeIf(id -> !seen.contains(id));
        activeConditions.keySet().removeIf(k -> !seen.contains(Long.valueOf(k.substring(0, k.indexOf(':')))));
        conditionSeverity.keySet().removeIf(k -> !seen.contains(Long.valueOf(k.substring(0, k.indexOf(':')))));
        Events.publish(new Events.TripsEvaluated());
    }

    /** Planned trips past their departure time that have not started: a heads-up, then an incident. */
    private void checkDepartures(Instant now) {
        SettingsService.RuleSnapshot rule = settings.rule("NOT_DEPARTED");
        int actionFrom = settings.getInt("risk.not-departed-action-min");
        Set<Long> needsAction = new HashSet<>();
        if (rule.enabled()) {
            List<Trip> planned = Db.read(() -> trips.byStatuses(List.of(TripStatus.PLANNED)));
            for (Trip t : planned) {
                long waiting = Duration.between(t.plannedStart, now).toMinutes();
                if (waiting < rule.threshold()) {
                    continue;
                }
                boolean action = waiting >= actionFrom;
                RiskBand light = action ? RiskBand.HIGH : RiskBand.MEDIUM;
                String detail = t.vehicle.registration + " was due to leave " + t.warehouse.name + " "
                    + waiting + " min ago; " + t.driver.fullName + " hasn't pressed Start trip";
                if (t.riskBand != light || t.riskScore != rule.points()) {
                    Db.tx(() -> trips.updateRisk(t.id, rule.points(), light, "+" + rule.points() + " " + rule.label() + " — " + detail, now));
                }
                if (action) {
                    needsAction.add(t.id);
                    Instant last = notDeparted.get(t.id);
                    if (last == null || Duration.between(last, now).compareTo(redetectEvery()) > 0) {
                        incidents.detect(new IncidentService.Detection(t.id, IncidentType.NOT_DEPARTED, RiskBand.HIGH,
                            t.code + " hasn't left " + t.warehouse.name + " (" + waiting + " min after its departure time)",
                            detail, t.vehicleId));
                        notDeparted.put(t.id, now);
                    }
                }
            }
        }
        for (Long id : List.copyOf(notDeparted.keySet())) {
            if (!needsAction.contains(id)) {
                notDeparted.remove(id);
                incidents.conditionCleared(id, IncidentType.NOT_DEPARTED);
            }
        }
    }

    private Duration redetectEvery() {
        return REDETECT_EVERY.multipliedBy((long) Math.max(1, clock.speed()));
    }

    private Outcome evaluate(LiveTrip lt, Instant now) {
        Trip trip = trips.find(lt.tripId).orElse(null);
        if (trip == null || trip.status != TripStatus.IN_PROGRESS) {
            return null;
        }
        trip.warehouse = null;
        List<Shipment> open = shipments.byTripAndStatuses(trip.id, List.of(ShipmentStatus.OUT_FOR_DELIVERY));
        EtaCalculator.TripEta eta = etaCalculator.compute(lt, trip.delayAdjustMin, now);
        Integer deviation = null;
        TripStop nextStop = null;
        for (TripStop stop : trip.stops) {
            if (stop.status.isDone() || !eta.byStop().containsKey(stop.id)) {
                continue;
            }
            Instant stopEta = eta.byStop().get(stop.id);
            if (nextStop == null) {
                nextStop = stop;
            }
            if (stopEta == null) {
                continue;
            }
            if (stop.eta == null || Math.abs(Duration.between(stop.eta, stopEta).toSeconds()) > 30) {
                trips.updateEta(stop.id, stopEta);
            }
            if (stop.plannedArrival != null) {
                int d = (int) Duration.between(stop.plannedArrival, stopEta).toMinutes();
                deviation = deviation == null ? d : Math.max(deviation, d);
            }
        }
        for (Shipment s : open) {
            if (s.deadline.isBefore(now) && !logDao.breachExists(s.id, "DEADLINE_PASSED")) {
                logDao.breach(s.id, trip.id, s.deadline, now, (int) Duration.between(s.deadline, now).toMinutes(), "DEADLINE_PASSED");
                shipments.flagDelayed(s.id);
            }
        }
        RiskAssessment assessment = riskEngine.assess(lt, eta, open, now);
        boolean bandChanged = assessment.band() != trip.riskBand;
        if (bandChanged || assessment.score() != trip.riskScore) {
            if (bandChanged || Math.abs(assessment.score() - trip.riskScore) >= 5) {
                logDao.riskEvaluation(trip.id, now, assessment.score(), assessment.band(), assessment.explanation());
            }
            trips.updateRisk(trip.id, assessment.score(), assessment.band(), assessment.explanation(), now);
        }
        String condition;
        Double lat = null;
        Double lng = null;
        synchronized (lt) {
            if (lt.position() != null) {
                lat = lt.position().lat();
                lng = lt.position().lng();
            }
            condition = condition(lt, assessment);
        }
        String warehouseName = trips.withResources(trip).warehouse.name;
        Instant nextEta = nextStop == null ? null : eta.byStop().get(nextStop.id);
        TripSummary summary = new TripSummary(trip.id, trip.code, trip.status.name(),
            lt.vehicleId, lt.registration, lt.driverName, warehouseName, trip.routeName(),
            (int) trip.completedStopCount(), trip.stops.size(), trip.progressPercent(),
            nextStop == null ? null : nextStop.name, nextEta, deviation,
            assessment.worstLateMinutes() > 0 ? assessment.worstLateMinutes() : null,
            assessment.shipmentsAtRisk() + assessment.shipmentsLate(),
            assessment.score(), assessment.band().name(),
            assessment.contributions().stream().limit(4).toList(),
            condition, lat == null ? "—" : GridReference.of(lat, lng), lat, lng,
            Math.round(eta.pace() * 100) / 100.0, scenarioOf.apply(trip.id));
        return new Outcome(summary, assessment, trip.code);
    }

    private static String condition(LiveTrip lt, RiskAssessment a) {
        if (lt.brokenDown()) {
            return "Breakdown";
        }
        if (a.has("LOCATION_STALE")) {
            return "GPS lost";
        }
        if (a.has("ROUTE_DEVIATION")) {
            return "Off route";
        }
        if (a.has("UNEXPECTED_STOP") || a.has("LONG_STOP")) {
            return "Stuck";
        }
        if (lt.currentStopAt() != null) {
            return "At stop";
        }
        return a.worstLateMinutes() > 0 ? "Running late" : "Driving";
    }

    private void raiseIncidents(LiveTrip lt, Outcome o, Instant now) {
        RiskAssessment a = o.assessment();
        condition(lt, IncidentType.SLA_RISK, a.has("PROJECTED_LATE"),
            () -> a.shipmentsLate() + (a.shipmentsLate() == 1 ? " parcel" : " parcels") + " will be late on " + o.tripCode()
                + " (worst " + a.worstLateMinutes() + " min after the promised time)",
            detail(a, "PROJECTED_LATE"), now);
        condition(lt, IncidentType.LOCATION_STALE, a.has("LOCATION_STALE"),
            () -> lt.registration + " has stopped sending its position", detail(a, "LOCATION_STALE"), now);
        condition(lt, IncidentType.ROUTE_DEVIATION, a.has("ROUTE_DEVIATION"),
            () -> lt.registration + " has left its planned road", detail(a, "ROUTE_DEVIATION"), now);
        boolean stuck = a.has("LONG_STOP") || a.has("UNEXPECTED_STOP");
        condition(lt, IncidentType.LONG_STOP, stuck,
            () -> a.has("UNEXPECTED_STOP") ? lt.registration + " is not moving, away from any delivery stop"
                : lt.registration + " is stuck at a stop for longer than planned",
            a.has("LONG_STOP") ? detail(a, "LONG_STOP") : detail(a, "UNEXPECTED_STOP"), now);
    }

    private void condition(LiveTrip lt, IncidentType type, boolean active, Supplier<String> title, String details, Instant now) {
        String key = lt.tripId + ":" + type;
        RiskBand severity = RiskBand.HIGH;
        if (active) {
            Instant last = activeConditions.get(key);
            RiskBand lastSeverity = conditionSeverity.get(key);
            if (last == null || lastSeverity != severity || Duration.between(last, now).compareTo(redetectEvery()) > 0) {
                incidents.detect(new IncidentService.Detection(lt.tripId, type, severity, title.get(), details, lt.vehicleId));
                activeConditions.put(key, now);
                conditionSeverity.put(key, severity);
            }
        } else if (activeConditions.remove(key) != null || !conditionSeverity.containsKey(key)) {
            conditionSeverity.put(key, RiskBand.LOW);
            incidents.conditionCleared(lt.tripId, type);
        }
    }

    private static String detail(RiskAssessment a, String code) {
        RiskAssessment.Contribution c = a.get(code);
        return c == null ? null : c.detail();
    }

    /** Worst first, then by code. */
    public List<TripSummary> summaries() {
        List<TripSummary> out = new ArrayList<>(latest.values());
        out.sort(Comparator.comparingInt(TripSummary::riskScore).reversed().thenComparing(TripSummary::code));
        return out;
    }

    public TripSummary summary(long tripId) {
        return latest.get(tripId);
    }

    public int shipmentsAtRisk() {
        return latest.values().stream().mapToInt(TripSummary::shipmentsAtRisk).sum();
    }
}
