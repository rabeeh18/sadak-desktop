package com.sadak.desktop.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sadak.desktop.core.GeoPoint;
import com.sadak.desktop.core.Polyline;
import com.sadak.desktop.db.AppConfig;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Road routes from the public OSRM server, with a straight-line estimate when it cannot be reached.
 * Routes already fetched are kept in a cache that is saved to disk with Java serialization
 * ({@code ~/.sadak/routes.cache}), so the next start does not ask the server again.
 */
public class RoutingService {

    private static final Logger log = Logger.getLogger(RoutingService.class.getName());
    private static final int CACHE_LIMIT = 400;
    private static final Path CACHE_FILE = AppConfig.HOME.resolve("routes.cache");

    /** A route over the waypoints, one leg per pair of consecutive points. */
    public record RoutePlan(String encodedGeometry, int distanceM, int durationS,
                            List<Integer> legDistancesM, List<Integer> legDurationsS, boolean estimated) implements Serializable {
    }

    private final String baseUrl;
    private final Duration timeout;
    private final double fallbackSpeedKph;
    private final double fallbackRoadFactor;
    private final HttpClient http;
    private long lastCallNanos;
    private boolean dirty;

    private final LinkedHashMap<String, RoutePlan> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, RoutePlan> eldest) {
            return size() > CACHE_LIMIT;
        }
    };

    public RoutingService(AppConfig config) {
        this.baseUrl = config.get("routing.osrm-base-url");
        this.timeout = Duration.ofSeconds(config.getInt("routing.timeout-seconds"));
        this.fallbackSpeedKph = config.getDouble("routing.fallback-speed-kph");
        this.fallbackRoadFactor = config.getDouble("routing.fallback-road-factor");
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
        loadCache();
    }

    public RoutePlan route(List<GeoPoint> waypoints) {
        if (waypoints.size() < 2) {
            throw new IllegalArgumentException("A route needs at least two waypoints");
        }
        String key = waypoints.stream().map(p -> String.format(java.util.Locale.ROOT, "%.5f,%.5f", p.lng(), p.lat()))
            .collect(Collectors.joining(";"));
        synchronized (cache) {
            RoutePlan cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
        }
        RoutePlan plan;
        try {
            plan = fetchFromOsrm(key, waypoints.size() - 1);
        } catch (RuntimeException e) {
            log.warning("OSRM routing failed (" + e.getMessage() + "); using a straight-line estimate");
            plan = straightLine(waypoints);
        }
        if (!plan.estimated()) {
            synchronized (cache) {
                cache.put(key, plan);
                dirty = true;
            }
        }
        return plan;
    }

    private RoutePlan fetchFromOsrm(String coordinates, int expectedLegs) {
        throttle();
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/route/v1/driving/" + coordinates
                + "?overview=full&geometries=polyline&steps=false"))
            .timeout(timeout)
            .header("User-Agent", "sadak-desktop/1.0")
            .GET().build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
        if (response.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }
        JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
        if (!"Ok".equals(root.get("code").getAsString())) {
            throw new IllegalStateException("OSRM returned " + root.get("code").getAsString());
        }
        JsonObject route = root.getAsJsonArray("routes").get(0).getAsJsonObject();
        List<Integer> legDistances = new ArrayList<>();
        List<Integer> legDurations = new ArrayList<>();
        JsonArray legs = route.getAsJsonArray("legs");
        for (JsonElement leg : legs) {
            legDistances.add((int) Math.round(leg.getAsJsonObject().get("distance").getAsDouble()));
            legDurations.add((int) Math.round(leg.getAsJsonObject().get("duration").getAsDouble()));
        }
        if (legDistances.size() != expectedLegs) {
            throw new IllegalStateException("OSRM returned " + legDistances.size() + " legs, expected " + expectedLegs);
        }
        return new RoutePlan(route.get("geometry").getAsString(),
            (int) Math.round(route.get("distance").getAsDouble()),
            (int) Math.round(route.get("duration").getAsDouble()),
            legDistances, legDurations, false);
    }

    /** A straight line between the points, lengthened by a road factor, at an average speed. */
    public RoutePlan straightLine(List<GeoPoint> waypoints) {
        List<Integer> legDistances = new ArrayList<>();
        List<Integer> legDurations = new ArrayList<>();
        List<GeoPoint> densified = new ArrayList<>();
        double speedMps = fallbackSpeedKph / 3.6;
        for (int i = 0; i < waypoints.size() - 1; i++) {
            GeoPoint a = waypoints.get(i);
            GeoPoint b = waypoints.get(i + 1);
            double d = a.distanceTo(b) * fallbackRoadFactor;
            legDistances.add((int) Math.round(d));
            legDurations.add((int) Math.round(d / speedMps));
            int steps = Math.max(1, (int) (a.distanceTo(b) / 500));
            for (int s = 0; s < steps; s++) {
                double t = (double) s / steps;
                densified.add(new GeoPoint(a.lat() + (b.lat() - a.lat()) * t, a.lng() + (b.lng() - a.lng()) * t));
            }
        }
        densified.add(waypoints.get(waypoints.size() - 1));
        int distance = legDistances.stream().mapToInt(Integer::intValue).sum();
        int duration = legDurations.stream().mapToInt(Integer::intValue).sum();
        return new RoutePlan(Polyline.encode(densified), distance, duration, legDistances, legDurations, true);
    }

    /** The public server asks for at most about one request a second. */
    private synchronized void throttle() {
        long waitNanos = 1_100_000_000L - (System.nanoTime() - lastCallNanos);
        if (waitNanos > 0) {
            try {
                Thread.sleep(waitNanos / 1_000_000, (int) (waitNanos % 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastCallNanos = System.nanoTime();
    }

    // ---------------------------------------------------------------- cache on disk (serialization)

    @SuppressWarnings("unchecked")
    private void loadCache() {
        if (!Files.exists(CACHE_FILE)) {
            return;
        }
        try (ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(Files.newInputStream(CACHE_FILE)))) {
            Map<String, RoutePlan> saved = (Map<String, RoutePlan>) in.readObject();
            synchronized (cache) {
                cache.putAll(saved);
            }
            log.info("Loaded " + saved.size() + " cached routes from " + CACHE_FILE);
        } catch (IOException | ClassNotFoundException | ClassCastException e) {
            log.warning("Ignoring unreadable route cache: " + e.getMessage());
        }
    }

    /** Writes the cache to a temporary file, then moves it into place, so a crash never leaves half a file. */
    public void saveCache() {
        Map<String, RoutePlan> copy;
        synchronized (cache) {
            if (!dirty) {
                return;
            }
            copy = new LinkedHashMap<>(cache);
            dirty = false;
        }
        try {
            Files.createDirectories(CACHE_FILE.getParent());
            Path tmp = CACHE_FILE.resolveSibling("routes.cache.tmp");
            try (ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                out.writeObject(copy);
            }
            Files.move(tmp, CACHE_FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.warning("Could not save the route cache: " + e.getMessage());
        }
    }
}
