package com.sadak.desktop.model;

import com.sadak.desktop.core.GeoPoint;

import java.time.LocalTime;

/** A distribution centre trucks leave from. */
public class Warehouse {

    public long id;
    public String code;
    public String name;
    public String city;
    public String address;
    public double lat;
    public double lng;
    public boolean active = true;
    public String deskPhone;
    public LocalTime deskOpens;
    public LocalTime deskCloses;

    public GeoPoint location() {
        return new GeoPoint(lat, lng);
    }

    public boolean deskOpenAt(LocalTime local) {
        return deskPhone != null && deskOpens != null && deskCloses != null
            && !local.isBefore(deskOpens) && local.isBefore(deskCloses);
    }
}
