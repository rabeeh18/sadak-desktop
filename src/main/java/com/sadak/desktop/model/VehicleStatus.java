package com.sadak.desktop.model;

import java.util.Set;

public enum VehicleStatus {
    AVAILABLE("Available"),
    ON_TRIP("On trip"),
    BROKEN_DOWN("Broken down"),
    MAINTENANCE("In workshop"),
    RETIRED("Retired");

    public static final Set<VehicleStatus> OFF_ROAD = Set.of(BROKEN_DOWN, MAINTENANCE, RETIRED);

    private final String label;

    VehicleStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
