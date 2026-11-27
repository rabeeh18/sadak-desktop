package com.sadak.desktop.model;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.GeoPoint;

import java.time.Instant;

/** One stop on a trip: a delivery, or a cargo transfer at a breakdown site. */
public class TripStop {

    public enum Kind { DELIVERY, TRANSFER }

    public long id;
    public long tripId;
    public int seq;
    public Kind kind = Kind.DELIVERY;
    public String name;
    public String address;
    public double lat;
    public double lng;
    public int serviceMin;
    public Instant plannedArrival;
    public Instant eta;
    public Instant actualArrival;
    public Instant actualDeparture;
    public StopStatus status = StopStatus.PENDING;
    public int routeVersionNo = 1;
    public int legIndex;

    public TripStop() {
    }

    public TripStop(Kind kind, String name, String address, GeoPoint location, int serviceMin) {
        this.kind = kind;
        this.name = name;
        this.address = address;
        this.lat = location.lat();
        this.lng = location.lng();
        this.serviceMin = serviceMin;
    }

    public void arrive(Instant at) {
        if (status != StopStatus.PENDING) {
            throw new BusinessException("Stop " + seq + " is already " + status.label().toLowerCase());
        }
        status = StopStatus.ARRIVED;
        actualArrival = at;
    }

    public void finish(StopStatus outcome, Instant at) {
        if (!outcome.isDone()) {
            throw new IllegalArgumentException("Not a final stop status: " + outcome);
        }
        if (status.isDone()) {
            throw new BusinessException("Stop " + seq + " is already " + status.label().toLowerCase());
        }
        if (actualArrival == null && outcome != StopStatus.SKIPPED) {
            actualArrival = at;
        }
        status = outcome;
        actualDeparture = at;
    }

    /** A different vehicle takes over: it has not been to this stop yet. */
    public void resetArrival() {
        if (status == StopStatus.ARRIVED) {
            status = StopStatus.PENDING;
            actualArrival = null;
        }
    }

    public GeoPoint location() {
        return new GeoPoint(lat, lng);
    }
}
