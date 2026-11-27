package com.sadak.desktop.core;

import java.time.Duration;
import java.time.Instant;

/**
 * The operational clock. In the demo, simulated time runs faster than real time (1x to 120x) and can be
 * paused; every service asks this clock, never {@link Instant#now()}, so the whole system stays in step.
 */
public final class SimClock {

    public static final double MIN_SPEED = 1;
    public static final double MAX_SPEED = 120;

    private Instant anchorSim = Instant.now();
    private long anchorRealNanos = System.nanoTime();
    private double speed = 1;
    private boolean paused;

    public synchronized Instant now() {
        if (paused) {
            return anchorSim;
        }
        long elapsedRealNanos = System.nanoTime() - anchorRealNanos;
        return anchorSim.plusNanos((long) (elapsedRealNanos * speed));
    }

    public synchronized double speed() {
        return speed;
    }

    public synchronized boolean paused() {
        return paused;
    }

    public synchronized void setSpeed(double newSpeed) {
        rebase();
        this.speed = Math.max(MIN_SPEED, Math.min(MAX_SPEED, newSpeed));
    }

    public synchronized void pause() {
        rebase();
        paused = true;
    }

    public synchronized void resume() {
        rebase();
        paused = false;
    }

    /** Restores a saved simulated time; never goes back before real time. */
    public synchronized void restore(Instant savedSimNow, double savedSpeed, boolean savedPaused) {
        Instant realNow = Instant.now();
        anchorSim = savedSimNow != null && savedSimNow.isAfter(realNow) ? savedSimNow : realNow;
        anchorRealNanos = System.nanoTime();
        speed = Math.max(MIN_SPEED, Math.min(MAX_SPEED, savedSpeed));
        paused = savedPaused;
    }

    public synchronized void advance(Duration by) {
        rebase();
        anchorSim = anchorSim.plus(by);
    }

    private void rebase() {
        anchorSim = now();
        anchorRealNanos = System.nanoTime();
    }
}
