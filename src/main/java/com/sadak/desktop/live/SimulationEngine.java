package com.sadak.desktop.live;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.GeoPoint;
import com.sadak.desktop.core.RouteLine;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.service.TripService;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;

/**
 * Drives the demo trucks along their real road routes, once a second. Each truck sends a position fix exactly
 * as a phone would, dwells at stops for their service time and records deliveries. Scenarios let a presenter
 * cause problems on purpose: slow down, get stuck, take a detour, lose GPS or break down.
 */
public class SimulationEngine {

    private static final Logger log = Logger.getLogger(SimulationEngine.class.getName());
    private static final String[] RECIPIENTS = {
        "Harpreet Kaur", "Rajinder Singh", "Sunita Devi", "Amit Sharma", "Kuldeep Gill", "Navneet Sandhu",
        "Simran Brar", "Gurdeep Dhillon", "Pooja Arora", "Jaspal Sidhu", "Manjit Grewal", "Ravi Kumar"};

    public enum Scenario { NORMAL, SLOW, BREAKDOWN, DETOUR, SILENT }

    private static final class SimState {
        int routeVersion;
        double distance;
        double speedFactor = 1;
        boolean silent;
        double detourStart = -1;
        double detourEnd = -1;
        double detourOffset;
        int extraDwellMin;
        double wobblePhase = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
        Scenario scenario = Scenario.NORMAL;
    }

    private final LiveFleet live;
    private final LocationIngestion ingestion;
    private final TripService tripService;
    private final TripDao trips;
    private final SimClock clock;
    private final Map<Long, SimState> states = new ConcurrentHashMap<>();
    private Instant lastTick;
    private int tickCount;

    public SimulationEngine(LiveFleet live, LocationIngestion ingestion, TripService tripService, TripDao trips, SimClock clock) {
        this.live = live;
        this.ingestion = ingestion;
        this.tripService = tripService;
        this.trips = trips;
        this.clock = clock;
    }

    public void forgetAll() {
        states.clear();
        lastTick = null;
    }

    public void tick() {
        Instant now = clock.now();
        double dt = lastTick == null ? 0 : Math.min(180, Duration.between(lastTick, now).toMillis() / 1000.0);
        lastTick = now;
        if (tickCount++ % 5 == 0) {
            startDueTrips(now);
        }
        for (LiveTrip lt : live.all()) {
            if (!lt.simulated) {
                continue;
            }
            try {
                step(lt, now, dt);
            } catch (RuntimeException e) {
                log.warning("Simulation step failed for " + lt.tripCode + ": " + e.getMessage());
            }
        }
        states.keySet().removeIf(tripId -> live.find(tripId).isEmpty());
        Events.publish(new Events.PositionsMoved());
    }

    /** Planned simulated trips start by themselves at their departure time. */
    private void startDueTrips(Instant now) {
        List<Trip> due = Db.read(() -> trips.byStatuses(List.of(TripStatus.PLANNED))).stream()
            .filter(t -> !t.plannedStart.isAfter(now) && t.vehicle.simulated && t.autoCompleteStops)
            .toList();
        for (Trip t : due) {
            try {
                tripService.start(t.id);
            } catch (RuntimeException e) {
                log.fine("Could not auto-start " + t.code + ": " + e.getMessage());
            }
        }
    }

    private void step(LiveTrip lt, Instant now, double dt) {
        SimState st = states.computeIfAbsent(lt.tripId, id -> new SimState());
        LiveTrip.OpenStop dwellingAt;
        LiveTrip.OpenStop next;
        RouteLine route = lt.route;
        synchronized (lt) {
            if (st.routeVersion != lt.routeVersionNo) {
                st.routeVersion = lt.routeVersionNo;
                st.distance = lt.progress();
                st.detourStart = -1;
            }
            dwellingAt = lt.currentStopAt();
            next = lt.nextStop();
        }
        double speedMps = 0;
        if (lt.brokenDown()) {
            st.scenario = Scenario.BREAKDOWN;
        } else if (dwellingAt != null) {
            Instant due = dwellingAt.arrivedAt.plus(Duration.ofMinutes(dwellingAt.serviceMin + st.extraDwellMin));
            if (!now.isBefore(due)) {
                finishStop(lt, dwellingAt);
                st.extraDwellMin = 0;
            }
        } else if (next != null && dt > 0) {
            st.wobblePhase += dt / 90.0;
            double wobble = 1 + 0.08 * Math.sin(st.wobblePhase);
            speedMps = lt.plannedSpeedAt(st.distance) * st.speedFactor * wobble;
            st.distance = Math.min(next.distanceAlong, st.distance + speedMps * dt);
        }
        RouteLine.Located located = route.locate(st.distance);
        GeoPoint position = located.point();
        if (st.detourStart >= 0 && st.distance >= st.detourStart && st.distance <= st.detourEnd) {
            double t = (st.distance - st.detourStart) / (st.detourEnd - st.detourStart);
            position = position.offset(Math.sin(Math.PI * t) * st.detourOffset, located.bearing() + 90);
        } else if (st.detourStart >= 0 && st.distance > st.detourEnd) {
            st.detourStart = -1;
            if (st.scenario == Scenario.DETOUR) {
                st.scenario = Scenario.NORMAL;
            }
        }
        if (!st.silent) {
            ingestion.ingest(lt.vehicleId, position, speedMps * 3.6, now);
        }
        if (next != null && dwellingAt == null && !lt.brokenDown() && st.distance >= next.distanceAlong - 1
                && next.status == StopStatus.PENDING) {
            tripService.arrive(lt.tripId, next.stopId);
        }
    }

    private void finishStop(LiveTrip lt, LiveTrip.OpenStop stop) {
        if (stop.kind == TripStop.Kind.TRANSFER) {
            tripService.completeTransfer(lt.tripId, stop.stopId);
        } else if (lt.autoCompleteStops) {
            String recipient = RECIPIENTS[(int) (Math.abs(stop.stopId * 31) % RECIPIENTS.length)];
            tripService.completeStop(lt.tripId, stop.stopId, recipient, "Simulated delivery", stop.location);
        }
    }

    public void apply(long tripId, Scenario scenario) {
        LiveTrip lt = live.find(tripId).orElseThrow(() -> new BusinessException("That trip is not on the road"));
        if (!lt.simulated) {
            throw new BusinessException(lt.tripCode + " uses a real location feed and cannot be simulated");
        }
        SimState st = states.computeIfAbsent(tripId, id -> new SimState());
        switch (scenario) {
            case NORMAL -> {
                st.speedFactor = 1;
                st.silent = false;
                st.detourStart = -1;
            }
            case SLOW -> st.speedFactor = 0.45;
            case SILENT -> st.silent = true;
            case DETOUR -> {
                st.detourStart = st.distance + 300;
                st.detourEnd = Math.min(lt.route.length() - 200, st.distance + 7000);
                st.detourOffset = 950;
                if (st.detourEnd <= st.detourStart) {
                    throw new BusinessException(lt.tripCode + " is too close to the end of its route for a detour");
                }
            }
            case BREAKDOWN -> tripService.reportBreakdown(tripId, "Engine failure reported by driver (simulated)");
        }
        st.scenario = scenario;
    }

    /** "Stuck 20 min": the next stop takes longer than planned. */
    public void extendStop(long tripId, int minutes) {
        LiveTrip lt = live.find(tripId).orElseThrow(() -> new BusinessException("That trip is not on the road"));
        SimState st = states.computeIfAbsent(lt.tripId, id -> new SimState());
        st.extraDwellMin += Math.max(1, Math.min(120, minutes));
    }

    public Scenario scenarioOf(long tripId) {
        SimState st = states.get(tripId);
        return st == null ? Scenario.NORMAL : st.scenario;
    }

    public int extraDwellOf(long tripId) {
        SimState st = states.get(tripId);
        return st == null ? 0 : st.extraDwellMin;
    }
}
