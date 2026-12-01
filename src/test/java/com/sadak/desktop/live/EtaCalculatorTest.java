package com.sadak.desktop.live;

import com.sadak.desktop.core.GeoPoint;
import com.sadak.desktop.core.RouteLine;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.TripStop;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ETA = planned road time × pace + time left at the current stop + service time of the stops in between. */
class EtaCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-12-01T05:00:00Z");
    private static final GeoPoint START = new GeoPoint(30.90, 75.85);

    private final EtaCalculator eta = new EtaCalculator();

    /** A 40 km road planned at one hour, with a stop half way (10 min service) and one at the end. */
    private LiveTrip trip(boolean brokenDown, int delayAdjust) {
        RouteLine route = new RouteLine(List.of(START, START.offset(40_000, 90)));
        double len = route.length();
        List<LiveTrip.OpenStop> stops = List.of(
            new LiveTrip.OpenStop(1, 1, "Half way", TripStop.Kind.DELIVERY, route.pointAt(len / 2), len / 2, 10, NOW, StopStatus.PENDING, null),
            new LiveTrip.OpenStop(2, 2, "End", TripStop.Kind.DELIVERY, route.pointAt(len), len, 10, NOW, StopStatus.PENDING, null));
        LiveTrip t = new LiveTrip(7, "TR-7", 3, "PB 10 AB 1234", "Test Driver", 1, route,
            List.of((int) (len / 2), (int) (len / 2)), List.of(1800, 1800), stops, true, true, delayAdjust, brokenDown);
        t.seedPosition(START, 0, NOW);
        return t;
    }

    @Test
    void etaIsPlannedDriveTimePlusServiceAtEarlierStops() {
        var result = eta.compute(trip(false, 0), 0, NOW);
        assertEquals(NOW.plusSeconds(1800), result.byStop().get(1L));
        assertEquals(NOW.plusSeconds(3600 + 600), result.byStop().get(2L), "the second stop waits for 10 min of service at the first");
    }

    @Test
    void dispatcherAdjustmentMovesEveryStop() {
        var result = eta.compute(trip(false, 0), 15, NOW);
        assertEquals(NOW.plusSeconds(1800 + 900), result.byStop().get(1L));
    }

    @Test
    void slowerPaceStretchesTheRemainingDrive() {
        LiveTrip t = trip(false, 0);
        double len = t.route.length();
        // 20 minutes of driving covered only 10 planned minutes of road: pace 2.0
        t.applyFix(START, 0, 0, 30, 90, NOW);
        t.applyFix(t.route.pointAt(len / 6), len / 6, 0, 30, 90, NOW.plus(Duration.ofMinutes(20)));
        Instant later = NOW.plus(Duration.ofMinutes(20));
        var result = eta.compute(t, 0, later);
        assertEquals(2.0, result.pace(), 0.05);
        long toHalfWay = Duration.between(later, result.byStop().get(1L)).toMinutes();
        assertEquals(40, toHalfWay, 1, "20 planned minutes left, at double the time");
    }

    @Test
    void timeLeftAtTheCurrentStopIsAdded() {
        LiveTrip t = trip(false, 0);
        t.applyFix(t.route.pointAt(t.route.length() / 2), t.route.length() / 2, 0, 0, 90, NOW);
        t.markArrived(1, NOW);
        var result = eta.compute(t, 0, NOW.plus(Duration.ofMinutes(4)));
        assertEquals(NOW, result.byStop().get(1L), "a stop the truck is at shows when it arrived");
        long toEnd = Duration.between(NOW.plus(Duration.ofMinutes(4)), result.byStop().get(2L)).toMinutes();
        assertEquals(36, toEnd, 1, "6 min of service left plus 30 min of road");
    }

    @Test
    void brokenDownTruckHasNoEta() {
        var result = eta.compute(trip(true, 0), 0, NOW);
        assertTrue(result.unknown());
        assertNull(result.byStop().get(1L));
    }
}
