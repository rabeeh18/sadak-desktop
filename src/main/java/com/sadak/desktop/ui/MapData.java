package com.sadak.desktop.ui;

import com.sadak.desktop.AppContext;
import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.live.LiveTrip;
import com.sadak.desktop.live.LocationIngestion;
import com.sadak.desktop.live.TripSummary;
import com.sadak.desktop.model.RouteVersion;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.Warehouse;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Turns the model into the plain maps and lists the map page understands (serialised to JSON by Gson). */
public final class MapData {

    private MapData() {
    }

    public static List<Map<String, Object>> warehouses(List<Warehouse> list) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Warehouse w : list) {
            out.add(Map.of("lat", w.lat, "lng", w.lng, "code", w.code, "name", w.name, "city", w.city,
                "grid", GridReference.of(w.lat, w.lng)));
        }
        return out;
    }

    public static List<Map<String, Object>> vehicles(List<Vehicle> list) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Vehicle v : list) {
            var p = v.lastPosition();
            out.add(Map.of("id", v.id, "registration", v.registration, "status", v.status.name(),
                "statusLabel", v.status.label(), "lat", p.lat(), "lng", p.lng()));
        }
        return out;
    }

    public static List<Map<String, Object>> trips(List<TripSummary> list) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (TripSummary t : list) {
            out.add(Map.of("tripId", t.tripId(), "code", t.code(), "riskBand", t.riskBand(), "registration", t.registration(),
                "driver", t.driver(), "condition", t.condition(), "grid", t.grid()));
        }
        return out;
    }

    /** One frame of truck positions; a truck whose fix is older than two simulated minutes is drawn as stale. */
    public static List<Map<String, Object>> positions(AppContext app) {
        Instant now = app.clock.now();
        List<Map<String, Object>> out = new ArrayList<>();
        for (LocationIngestion.Fix f : app.ingestion.latestFixes().values()) {
            Long trip = app.live.forVehicle(f.vehicleId()).map(lt -> lt.tripId).orElse(null);
            if (trip == null) {
                continue;
            }
            Map<String, Object> m = new HashMap<>();
            m.put("v", f.vehicleId());
            m.put("trip", trip);
            m.put("lat", f.position().lat());
            m.put("lng", f.position().lng());
            m.put("h", f.heading());
            m.put("stale", Duration.between(f.at(), now).toSeconds() > 120);
            out.add(m);
        }
        for (LiveTrip lt : app.live.all()) {
            if (!app.ingestion.latestFixes().containsKey(lt.vehicleId) && lt.position() != null) {
                Map<String, Object> m = new HashMap<>();
                m.put("v", lt.vehicleId);
                m.put("trip", lt.tripId);
                m.put("lat", lt.position().lat());
                m.put("lng", lt.position().lng());
                m.put("h", lt.heading());
                m.put("stale", true);
                out.add(m);
            }
        }
        return out;
    }

    public static List<Map<String, Object>> activeRoutes(AppContext app) {
        List<Map<String, Object>> out = new ArrayList<>();
        Db.read(() -> {
            for (LiveTrip lt : app.live.all()) {
                app.tripDao.activeRoute(lt.tripId).ifPresent(r -> out.add(Map.of("tripId", lt.tripId, "geometry", r.geometry)));
            }
            return null;
        });
        return out;
    }

    private static Long ms(Instant i) {
        return i == null ? null : i.toEpochMilli();
    }

    /** The selected trip drawn in full: routes, road travelled, stops, warehouse. */
    public static Map<String, Object> tripDetail(AppContext app, Trip trip, boolean fit, boolean withTruck, boolean instant) {
        Map<String, Object> d = new LinkedHashMap<>();
        List<RouteVersion> routes = Db.read(() -> app.tripDao.routes(trip.id));
        List<Map<String, Object>> r = new ArrayList<>();
        routes.forEach(rv -> r.add(Map.of("geometry", rv.geometry, "active", rv.active)));
        d.put("routes", r);
        d.put("trail", Db.read(() -> app.logDao.trail(trip.id)));
        List<Shipment> shipments = Db.read(() -> app.shipmentDao.byTrip(trip.id));
        Map<Long, Instant> deadline = new HashMap<>();
        for (Shipment s : shipments) {
            if (s.stopId != null) {
                deadline.merge(s.stopId, s.deadline, (a, b) -> a.isBefore(b) ? a : b);
            }
        }
        long nextId = trip.stops.stream().filter(s -> s.status == StopStatus.PENDING || s.status == StopStatus.ARRIVED)
            .findFirst().map(s -> s.id).orElse(-1L);
        List<Map<String, Object>> stops = new ArrayList<>();
        for (TripStop s : trip.stops) {
            Map<String, Object> m = new HashMap<>();
            m.put("seq", s.seq);
            m.put("name", s.name);
            m.put("lat", s.lat);
            m.put("lng", s.lng);
            m.put("status", s.status.name());
            m.put("kind", s.kind.name());
            m.put("next", s.id == nextId);
            m.put("eta", ms(s.eta));
            m.put("deadline", ms(deadline.get(s.id)));
            stops.add(m);
        }
        d.put("stops", stops);
        Warehouse w = trip.warehouse;
        if (w != null) {
            d.put("warehouse", Map.of("lat", w.lat, "lng", w.lng, "code", w.code));
        }
        if (withTruck) {
            app.live.find(trip.id).ifPresent(lt -> {
                if (lt.position() != null) {
                    TripSummary s = app.monitoring.summary(trip.id);
                    d.put("truck", Map.of("lat", lt.position().lat(), "lng", lt.position().lng(), "h", lt.heading(),
                        "label", trip.code, "band", s == null ? "LOW" : s.riskBand()));
                }
            });
        }
        d.put("fit", fit);
        d.put("instant", instant);
        return d;
    }
}
