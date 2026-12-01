package com.sadak.desktop.core;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimClockTest {

    @Test
    void restoreCarriesOnFromTheSavedTimeNotToday() {
        SimClock clock = new SimClock();
        Instant saved = Instant.parse("2026-11-28T09:30:00Z");
        clock.restore(saved, 30, true);
        assertEquals(saved, clock.now(), "a paused clock restored two days later still shows the saved time");
        assertEquals(30, clock.speed());
    }

    @Test
    void speedIsKeptBetweenOneAndOneHundredTwenty() {
        SimClock clock = new SimClock();
        clock.setSpeed(500);
        assertEquals(SimClock.MAX_SPEED, clock.speed());
        clock.setSpeed(0);
        assertEquals(SimClock.MIN_SPEED, clock.speed());
    }

    @Test
    void pausedClockStandsStillAndAdvanceMovesIt() throws InterruptedException {
        SimClock clock = new SimClock();
        clock.pause();
        Instant t = clock.now();
        Thread.sleep(30);
        assertEquals(t, clock.now());
        clock.advance(Duration.ofMinutes(15));
        assertEquals(t.plus(Duration.ofMinutes(15)), clock.now());
    }

    @Test
    void runningClockMovesAtItsSpeed() throws InterruptedException {
        SimClock clock = new SimClock();
        clock.restore(Instant.parse("2026-11-28T09:30:00Z"), 60, false);
        Instant a = clock.now();
        Thread.sleep(200);
        long simMillis = Duration.between(a, clock.now()).toMillis();
        assertTrue(simMillis >= 60 * 150, "0.2 s at 60x should be about 12 s of simulated time, was " + simMillis + " ms");
    }
}
