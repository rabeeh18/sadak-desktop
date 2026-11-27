package com.sadak.desktop.service;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.IncidentDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.db.DataException;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Incident;
import com.sadak.desktop.model.IncidentAction;
import com.sadak.desktop.model.IncidentStatus;
import com.sadak.desktop.model.IncidentType;
import com.sadak.desktop.model.RiskBand;
import com.sadak.desktop.model.Role;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStop;

import java.time.Instant;
import java.util.List;

/**
 * Opening, updating and closing incidents, and the fixes a dispatcher applies to them.
 * At most one incident is open per trip and type: the database enforces it with a unique index, and
 * {@link #detect} retries in a fresh transaction when two threads race to open the same one.
 */
public class IncidentService {

    private final IncidentDao incidents;
    private final TripDao trips;
    private final TripService tripService;
    private final ShipmentService shipmentService;
    private final RecommendationService recommendations;
    private final NotificationService notifications;
    private final SettingsService settings;
    private final Audit audit;
    private final SimClock clock;

    public IncidentService(IncidentDao incidents, TripDao trips, TripService tripService, ShipmentService shipmentService,
                           RecommendationService recommendations, NotificationService notifications,
                           SettingsService settings, Audit audit, SimClock clock) {
        this.incidents = incidents;
        this.trips = trips;
        this.tripService = tripService;
        this.shipmentService = shipmentService;
        this.recommendations = recommendations;
        this.notifications = notifications;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
        listen();
    }

    public record Detection(long tripId, IncidentType type, RiskBand severity, String title, String details, Long vehicleId) {
    }

    /** Problems that come from what happened on the trip rather than from monitoring. */
    private void listen() {
        Events.on(Events.VehicleBrokeDown.class, e -> {
            Trip trip = Db.read(() -> trips.get(e.tripId()));
            long remaining = trip.stops.stream().filter(s -> !s.status.isDone()).count();
            detect(new Detection(e.tripId(), IncidentType.BREAKDOWN, RiskBand.HIGH,
                trip.vehicle.registration + " broke down on " + trip.code + " with " + remaining + " stops remaining",
                e.note(), trip.vehicleId));
        });
        Events.on(Events.TripEnded.class, e -> closeTransientForTrip(e.tripId()));
    }

    // ---------------------------------------------------------------- detection

    public Incident detect(Detection d) {
        DataException last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                return Db.newTx(() -> upsert(d));
            } catch (DataException race) {
                if (!race.isDuplicateKey() && !race.retryable()) {
                    throw race;
                }
                last = race;
            }
        }
        throw last;
    }

    private Incident upsert(Detection d) {
        Instant now = clock.now();
        var open = incidents.findOpen(d.tripId(), d.type());
        if (open.isPresent()) {
            Incident existing = open.get();
            boolean worse = existing.redetect(d.severity(), d.title(), d.details(), now);
            incidents.update(existing);
            if (worse && d.severity().atLeast(RiskBand.HIGH)) {
                notifyDispatchers(existing, "Incident worsened: ");
            }
            publish(existing, "updated");
            return existing;
        }
        Incident created = new Incident();
        created.code = incidents.nextCode();
        created.type = d.type();
        created.severity = d.severity();
        created.tripId = d.tripId();
        created.vehicleId = d.vehicleId();
        created.title = d.title();
        created.details = d.details();
        created.detectedAt = now;
        created.lastDetectedAt = now;
        incidents.insert(created);
        created.tripCode = trips.find(d.tripId()).map(t -> t.code).orElse(null);
        audit.record("INCIDENT_DETECTED", "INCIDENT", created.id, created.code + " " + d.type().label() + ": " + d.title());
        if (d.severity().atLeast(RiskBand.HIGH)) {
            notifyDispatchers(created, "");
        }
        publish(created, "opened");
        return created;
    }

    /** The condition went away: close it if nobody picked it up, otherwise note it on the timeline. */
    public void conditionCleared(long tripId, IncidentType type) {
        Db.newTxVoid(() -> incidents.findOpen(tripId, type).ifPresent(incident -> {
            if (!type.autoClears() || incident.conditionCleared) {
                return;
            }
            Instant now = clock.now();
            if (incident.status == IncidentStatus.DETECTED) {
                incident.resolve("Fixed itself: the problem went away before anyone picked it up", now);
                incidents.update(incident);
                incidents.insertAction(new IncidentAction(incident.id, IncidentAction.Kind.RESOLVED, "Fixed itself", Session.SYSTEM, now));
                audit.record("INCIDENT_AUTO_RESOLVED", "INCIDENT", incident.id, incident.code + " fixed itself");
            } else {
                incident.conditionCleared = true;
                incidents.update(incident);
                incidents.insertAction(new IncidentAction(incident.id, IncidentAction.Kind.CONDITION_CLEARED,
                    "The problem went away; close it when you are done", Session.SYSTEM, now));
            }
            publish(incident, "updated");
        }));
    }

    public void closeTransientForTrip(long tripId) {
        Db.newTxVoid(() -> {
            Instant now = clock.now();
            for (Incident i : incidents.openForTrip(tripId)) {
                if (i.status == IncidentStatus.DETECTED && i.type.autoClears()) {
                    i.resolve("Trip ended", now);
                    incidents.update(i);
                    incidents.insertAction(new IncidentAction(i.id, IncidentAction.Kind.RESOLVED, "Trip ended", Session.SYSTEM, now));
                    publish(i, "resolved");
                }
            }
        });
    }

    // ---------------------------------------------------------------- what a dispatcher does

    public void acknowledge(long id) {
        Db.tx(() -> {
            Incident i = incidents.get(id);
            i.acknowledge(Session.username(), clock.now());
            incidents.update(i);
            record(i, IncidentAction.Kind.ACKNOWLEDGED, null);
            audit.record("INCIDENT_ACKNOWLEDGED", "INCIDENT", id, i.code + " acknowledged by " + Session.username());
            publish(i, "updated");
        });
    }

    public void recordAction(long id, IncidentAction.Kind kind, String note) {
        Db.tx(() -> {
            Incident i = incidents.get(id);
            i.actionTaken(Session.username(), clock.now());
            incidents.update(i);
            record(i, kind, note);
            audit.record("INCIDENT_ACTION", "INCIDENT", id, i.code + " " + kind.label().toLowerCase()
                + (note == null || note.isBlank() ? "" : ": " + note.trim()));
            publish(i, "updated");
        });
    }

    public void resolve(long id, String resolution) {
        if (resolution == null || resolution.isBlank()) {
            throw new BusinessException("Describe how the incident was resolved");
        }
        Db.tx(() -> {
            Incident i = incidents.get(id);
            i.resolve(resolution.trim(), clock.now());
            incidents.update(i);
            record(i, IncidentAction.Kind.RESOLVED, resolution.trim());
            audit.record("INCIDENT_RESOLVED", "INCIDENT", id, i.code + " resolved: " + resolution.trim());
            publish(i, "resolved");
        });
    }

    /** "Give customer a new time", then close: one transaction. */
    public String giveNewTime(long id) {
        return Db.tx(() -> {
            Incident i = incidents.get(id);
            List<String> changed = shipmentService.newPromisedTimes(tripId(i), settings.getInt("risk.late-action-min"));
            if (changed.isEmpty()) {
                throw new BusinessException("No parcel on this trip is late any more");
            }
            String summary = String.join(", ", changed);
            recordAction(id, IncidentAction.Kind.NEW_TIME, summary);
            resolve(id, "Customers given a new time: " + summary);
            return "New time given: " + summary + ". Customers see it on the tracking page.";
        });
    }

    /** "Call the driver": what they said goes on the timeline and closes the incident. */
    public void driverCalled(long id, String note) {
        requireText(note, "Write down what the driver said");
        Db.tx(() -> {
            recordAction(id, IncidentAction.Kind.CONTACTED_DRIVER, note.trim());
            resolve(id, "Driver called: " + note.trim());
        });
    }

    public void contactDriver(long id, String note) {
        requireText(note, "Write down what the driver said");
        recordAction(id, IncidentAction.Kind.CONTACTED_DRIVER, note.trim());
    }

    public void addNote(long id, String note) {
        requireText(note, "The note is empty");
        recordAction(id, IncidentAction.Kind.NOTE, note.trim());
    }

    public void adjustEta(long id, int minutes, String note) {
        Db.tx(() -> {
            Incident i = incidents.get(id);
            tripService.adjustDelay(tripId(i), minutes, note);
            recordAction(id, IncidentAction.Kind.ADJUSTED_ETA, Fmt.delta(minutes) + (note == null || note.isBlank() ? "" : ": " + note));
        });
    }

    public void recalculate(long id) {
        Db.tx(() -> {
            Incident i = incidents.get(id);
            tripService.recalculateRoute(tripId(i), "Recalculated for " + i.code);
            recordAction(id, IncidentAction.Kind.RECALCULATED_ROUTE, "New route from the vehicle's current position");
        });
    }

    public void failStop(long id, long stopId, String reason) {
        Db.tx(() -> {
            Incident i = incidents.get(id);
            tripService.failStop(tripId(i), stopId, reason);
            recordAction(id, IncidentAction.Kind.MARKED_FAILED, reason);
        });
    }

    /** Reassigns without closing the incident (the dispatcher picked a truck and driver by hand). */
    public String reassign(long id, long vehicleId, long driverId, String reason) {
        return Db.tx(() -> {
            Incident i = incidents.get(id);
            String from = trips.get(tripId(i)).vehicle.registration;
            tripService.reassign(tripId(i), vehicleId, driverId, reason == null || reason.isBlank() ? "Reassigned for " + i.code : reason);
            Trip after = trips.get(tripId(i));
            recordAction(id, IncidentAction.Kind.REASSIGNED, from + " → " + after.vehicle.registration + " with " + after.driver.fullName);
            return "Remaining stops moved to " + after.vehicle.registration + ".";
        });
    }

    /**
     * "Send replacement truck": the best candidate (or the chosen one) takes over the trip, the remaining cargo
     * and stops move to it, and the incident closes, all in a single transaction.
     */
    public String sendReplacement(long id, Long vehicleId, Long driverId) {
        return Db.tx(() -> {
            Incident i = incidents.get(id);
            long trip = tripId(i);
            long v = vehicleId == null ? -1 : vehicleId;
            long d = driverId == null ? -1 : driverId;
            if (vehicleId == null || driverId == null) {
                var best = recommendations.forTrip(trip).candidates().stream().findFirst()
                    .orElseThrow(() -> new BusinessException("No free truck and driver nearby. Open the incident to choose one."));
                v = best.vehicleId();
                d = best.driverId();
            }
            String from = trips.get(trip).vehicle.registration;
            tripService.reassign(trip, v, d, "Replacement for " + i.code);
            Trip after = trips.get(trip);
            String what = from + " → " + after.vehicle.registration + " with " + after.driver.fullName;
            recordAction(id, IncidentAction.Kind.REASSIGNED, what);
            resolve(id, "Replacement sent: " + what);
            return "Replacement sent: " + after.vehicle.registration + " collects the cargo, then continues.";
        });
    }

    // ---------------------------------------------------------------- reading

    public Incident get(long id) {
        return Db.read(() -> incidents.get(id));
    }

    public List<IncidentAction> actionsOf(long id) {
        return Db.read(() -> incidents.actions(id));
    }

    /** The stop the driver is at or heading to: the one a dispatcher can mark failed. */
    public TripStop currentStop(Trip trip) {
        return trip.nextOpenStop().orElse(null);
    }

    private void record(Incident i, IncidentAction.Kind kind, String note) {
        incidents.insertAction(new IncidentAction(i.id, kind, note == null || note.isBlank() ? null : note.trim(),
            Session.username(), clock.now()));
    }

    private void notifyDispatchers(Incident i, String prefix) {
        notifications.notifyRole(Role.DISPATCHER, i.severity, prefix + i.type.label() + " · " + (i.tripCode == null ? "" : i.tripCode),
            i.title, "incident:" + i.id);
    }

    private void publish(Incident i, String change) {
        Events.publish(new Events.IncidentChanged(i.id, i.tripId == null ? 0 : i.tripId, change));
    }

    private static long tripId(Incident i) {
        if (i.tripId == null) {
            throw new BusinessException(i.code + " is not linked to a trip");
        }
        return i.tripId;
    }

    private static void requireText(String s, String message) {
        if (s == null || s.isBlank()) {
            throw new BusinessException(message);
        }
    }
}
