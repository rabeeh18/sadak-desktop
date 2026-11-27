package com.sadak.desktop.model;

import com.sadak.desktop.core.BusinessException;

import java.time.Instant;

/** A customer's complaint about a parcel; it goes to the parcel's warehouse desk. */
public class Complaint {

    public enum Status { NEW, IN_PROGRESS, RESOLVED }

    public long id;
    public String code;
    public long shipmentId;
    public long warehouseId;
    public ComplaintCategory category;
    public String message;
    public String callbackPhone;
    public Status status = Status.NEW;
    public Instant createdAt;
    public String handledBy;
    public Instant takenAt;
    public boolean sentToDispatch;
    public String reply;
    public Instant resolvedAt;
    public int version;

    /** Loaded on demand. */
    public String trackingNo;
    public String warehouseName;
    public String destName;

    public void take(String by, Instant at) {
        requireOpen();
        status = Status.IN_PROGRESS;
        handledBy = by;
        if (takenAt == null) {
            takenAt = at;
        }
    }

    public void sendToDispatch() {
        requireOpen();
        if (sentToDispatch) {
            throw new BusinessException(code + " has already been sent to dispatch");
        }
        sentToDispatch = true;
    }

    public void resolve(String by, String reply, Instant at) {
        requireOpen();
        if (takenAt == null) {
            takenAt = at;
        }
        handledBy = by;
        this.reply = reply;
        status = Status.RESOLVED;
        resolvedAt = at;
    }

    private void requireOpen() {
        if (status == Status.RESOLVED) {
            throw new BusinessException(code + " is already resolved");
        }
    }

    public boolean isOpen() {
        return status != Status.RESOLVED;
    }

    /** "98xxxxx210": enough for the desk to recognise the caller. */
    public String maskedPhone() {
        String p = callbackPhone;
        return p.length() <= 5 ? p : p.substring(0, 2) + "x".repeat(p.length() - 5) + p.substring(p.length() - 3);
    }
}
