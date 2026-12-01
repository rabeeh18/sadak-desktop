package com.sadak.desktop.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeometryTest {

    private static final GeoPoint LUDHIANA = new GeoPoint(30.9010, 75.8573);
    private static final GeoPoint JALANDHAR = new GeoPoint(31.3260, 75.5762);

    @Test
    void haversineDistanceBetweenTwoCities() {
        double km = LUDHIANA.distanceTo(JALANDHAR) / 1000;
        assertEquals(54.0, km, 1.5, "Ludhiana to Jalandhar is about 54 km in a straight line");
    }

    @Test
    void offsetThenDistanceComesBack() {
        GeoPoint moved = LUDHIANA.offset(2500, 90);
        assertEquals(2500, LUDHIANA.distanceTo(moved), 1);
        assertEquals(90, LUDHIANA.bearingTo(moved), 0.5);
    }

    @Test
    void polylineEncodeDecodeRoundTrip() {
        List<GeoPoint> points = List.of(LUDHIANA, new GeoPoint(31.1, 75.7), JALANDHAR);
        List<GeoPoint> back = Polyline.decode(Polyline.encode(points));
        assertEquals(points.size(), back.size());
        for (int i = 0; i < points.size(); i++) {
            assertEquals(points.get(i).lat(), back.get(i).lat(), 1e-5);
            assertEquals(points.get(i).lng(), back.get(i).lng(), 1e-5);
        }
    }

    @Test
    void projectingAPositionOntoTheRoute() {
        RouteLine route = new RouteLine(List.of(LUDHIANA, LUDHIANA.offset(10_000, 90)));
        GeoPoint beside = LUDHIANA.offset(4_000, 90).offset(120, 0);
        RouteLine.Projection p = route.project(beside, 0);
        assertEquals(4_000, p.distanceAlong(), 15);
        assertEquals(120, p.offsetMeters(), 5);
    }

    @Test
    void routeThatDoublesBackKeepsTheTruckOnTheLegItIsDriving() {
        GeoPoint a = LUDHIANA;
        GeoPoint b = a.offset(5_000, 90);
        RouteLine route = new RouteLine(List.of(a, b, a.offset(200, 0)));
        // 7 km along: on the way back, although the same spot was passed at 3 km
        GeoPoint onTheWayBack = route.pointAt(7_000);
        RouteLine.Projection p = route.project(onTheWayBack, 6_500);
        assertTrue(p.distanceAlong() > 6_000, "projected " + p.distanceAlong());
    }

    @Test
    void gridReferencesMatchTheMapSquares() {
        assertEquals("I7", GridReference.of(LUDHIANA), "column I (75.75 to 76.00 E), row 7 (30.80 to 31.05 N)");
        assertEquals("A1", GridReference.of(GridReference.NORTH - 0.01, GridReference.WEST + 0.01));
        assertEquals("—", GridReference.of(28.6, 77.2));
    }
}
