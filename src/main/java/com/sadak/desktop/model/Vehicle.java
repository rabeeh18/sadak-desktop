package com.sadak.desktop.model;

import com.sadak.desktop.core.GeoPoint;

import java.time.Instant;

public class Vehicle {

    public long id;
    public String registration;
    public String type;
    public int capacityKg;
    public long homeWarehouseId;
    public String homeWarehouseName;
    public String homeWarehouseCode;
    public double homeLat;
    public double homeLng;
    public VehicleStatus status = VehicleStatus.AVAILABLE;
    public Double lastLat;
    public Double lastLng;
    public Instant lastSeenAt;
    public boolean simulated = true;

    /** Last known position, or its home warehouse when it has never reported one. */
    public GeoPoint lastPosition() {
        return lastLat == null ? new GeoPoint(homeLat, homeLng) : new GeoPoint(lastLat, lastLng);
    }
}
