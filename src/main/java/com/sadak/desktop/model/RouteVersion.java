package com.sadak.desktop.model;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** One version of a trip's road route; a reroute deactivates the old one and adds the next number. */
public class RouteVersion {

    public long id;
    public long tripId;
    public int versionNo;
    public boolean active = true;
    public String geometry;
    public int distanceM;
    public int durationS;
    public String legDistancesM;
    public String legDurationsS;
    public boolean estimated;
    public String reason;
    public String createdBy;
    public Instant createdAt;

    public List<Integer> legDistances() {
        return split(legDistancesM);
    }

    public List<Integer> legDurations() {
        return split(legDurationsS);
    }

    public static String join(List<Integer> values) {
        return values.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    private static List<Integer> split(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(",")).map(String::trim).map(Integer::valueOf).toList();
    }
}
