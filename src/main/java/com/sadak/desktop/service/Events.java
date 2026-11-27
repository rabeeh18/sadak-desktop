package com.sadak.desktop.service;

import com.sadak.desktop.db.Db;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * An in-process event bus. Events published inside a transaction are delivered only after it commits,
 * so a listener never acts on data that might still be rolled back.
 */
public final class Events {

    private static final Logger log = Logger.getLogger(Events.class.getName());

    // ---------------------------------------------------------------- what happens to a trip

    public record RouteActivated(long tripId) {
    }

    public record TripEnded(long tripId) {
    }

    public record StopArrived(long tripId, long stopId) {
    }

    public record StopCompleted(long tripId, long stopId) {
    }

    public record StopFailed(long tripId, long stopId, String reason) {
    }

    public record VehicleBrokeDown(long tripId, long vehicleId, String note) {
    }

    public record TripChanged(long tripId) {
    }

    // ---------------------------------------------------------------- what the screens listen to

    /** An incident was opened, changed or closed. */
    public record IncidentChanged(long incidentId, long tripId, String change) {
    }

    /** A notification for dispatchers (shown as a toast and in the bell). */
    public record Notified(String severity, String title, String body) {
    }

    /** Something on a warehouse desk changed: a complaint or a customer note. */
    public record DeskChanged(long warehouseId) {
    }

    /** The demo was reset. */
    public record DemoReset() {
    }

    /** The simulation moved the trucks (about once a second). */
    public record PositionsMoved() {
    }

    /** Monitoring finished a pass over every live trip (every four seconds). */
    public record TripsEvaluated() {
    }

    private record Listener(Class<?> type, Consumer<Object> action) {
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private Events() {
    }

    @SuppressWarnings("unchecked")
    public static <E> Runnable on(Class<E> type, Consumer<E> action) {
        Listener listener = new Listener(type, e -> action.accept((E) e));
        LISTENERS.add(listener);
        return () -> LISTENERS.remove(listener);
    }

    public static void publish(Object event) {
        Db.afterCommit(() -> deliver(event));
    }

    private static void deliver(Object event) {
        for (Listener l : LISTENERS) {
            if (l.type().isInstance(event)) {
                try {
                    l.action().accept(event);
                } catch (RuntimeException e) {
                    log.log(Level.WARNING, "Listener for " + event.getClass().getSimpleName() + " failed", e);
                }
            }
        }
    }
}
