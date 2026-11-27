package com.sadak.desktop.model;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.GeoPoint;

import java.time.Instant;

/** A parcel booked at a warehouse for a customer. */
public class Shipment {

    public long id;
    public String trackingNo;
    public long originWarehouseId;
    public String originName;
    public String originCode;
    public String recipientName;
    public String recipientPhone;
    public String destName;
    public String destAddress;
    public String destPin;
    public double destLat;
    public double destLng;
    public int weightKg;
    public Instant deadline;
    public ShipmentStatus status = ShipmentStatus.CREATED;
    public Long tripId;
    public Long stopId;
    public Instant deliveredAt;
    public String failureReason;
    public int attempts;
    public boolean wasDelayed;
    public String customerNote;
    public Instant customerNoteAt;
    public Instant createdAt;

    /** Loaded on demand. */
    public String tripCode;
    public Instant stopEta;

    /** Moves to the next status if the life cycle allows it; returns the old one. */
    public ShipmentStatus transition(ShipmentStatus next) {
        if (!status.canMoveTo(next)) {
            throw new BusinessException("Shipment " + trackingNo + " cannot go from "
                + status.label().toLowerCase() + " to " + next.label().toLowerCase());
        }
        ShipmentStatus old = status;
        status = next;
        return old;
    }

    public void markDelivered(Instant at) {
        transition(ShipmentStatus.DELIVERED);
        deliveredAt = at;
        attempts++;
        if (at.isAfter(deadline)) {
            wasDelayed = true;
        }
    }

    public void markFailed(String reason) {
        transition(ShipmentStatus.FAILED);
        failureReason = reason;
        attempts++;
        wasDelayed = true;
    }

    public void changeDeadline(Instant newDeadline) {
        if (status.isFinal()) {
            throw new BusinessException("Shipment " + trackingNo + " is already " + status.label().toLowerCase());
        }
        deadline = newDeadline;
    }

    public void leaveNote(String note, Instant at) {
        if (status.isFinal()) {
            throw new BusinessException("This parcel is already " + status.label().toLowerCase());
        }
        customerNote = note;
        customerNoteAt = note == null ? null : at;
    }

    public GeoPoint destination() {
        return new GeoPoint(destLat, destLng);
    }
}
