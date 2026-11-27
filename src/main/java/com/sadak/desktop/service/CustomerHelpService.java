package com.sadak.desktop.service;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.ComplaintDao;
import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Complaint;
import com.sadak.desktop.model.ComplaintCategory;
import com.sadak.desktop.model.Role;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;

import java.time.Duration;

/** What a customer can do from the tracking page, and how the warehouse desk answers. */
public class CustomerHelpService {

    public static final int NOTE_MAX = 200;
    public static final int MESSAGE_MAX = 500;
    public static final Duration AFTER_DELIVERY = Duration.ofDays(7);

    private final ShipmentDao shipments;
    private final ComplaintDao complaints;
    private final NotificationService notifications;
    private final Audit audit;
    private final SimClock clock;

    public CustomerHelpService(ShipmentDao shipments, ComplaintDao complaints, NotificationService notifications,
                               Audit audit, SimClock clock) {
        this.shipments = shipments;
        this.complaints = complaints;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
    }

    /** A note for the driver ("leave it with the chemist next door"); an empty note removes it. */
    public void leaveNote(long shipmentId, String note) {
        String text = note == null ? "" : note.strip().replaceAll("\\s+", " ");
        if (text.length() > NOTE_MAX) {
            throw new BusinessException("Keep the note to " + NOTE_MAX + " characters");
        }
        Db.tx(() -> {
            Shipment s = shipments.lock(shipmentId);
            if (s.status == ShipmentStatus.FAILED) {
                throw new BusinessException("This delivery attempt is over. Call the warehouse desk to arrange the next one.");
            }
            s.leaveNote(text.isEmpty() ? null : text, clock.now());
            shipments.update(s);
            audit.record(text.isEmpty() ? "CUSTOMER_NOTE_REMOVED" : "CUSTOMER_NOTE", "SHIPMENT", shipmentId,
                text.isEmpty() ? "Customer removed their note for " + s.trackingNo : "Customer note for " + s.trackingNo + ": " + text);
            Events.publish(new Events.DeskChanged(s.originWarehouseId));
        });
    }

    public Complaint file(long shipmentId, ComplaintCategory category, String message, String phone) {
        if (category == null) {
            throw new BusinessException("Pick what went wrong");
        }
        String text = message == null ? "" : message.strip();
        if (text.isEmpty()) {
            throw new BusinessException("Tell us a little about what went wrong");
        }
        if (text.length() > MESSAGE_MAX) {
            throw new BusinessException("Keep it to " + MESSAGE_MAX + " characters");
        }
        String number = phoneNumber(phone);
        return Db.tx(() -> {
            Shipment s = shipments.lock(shipmentId);
            if (s.status == ShipmentStatus.CANCELLED) {
                throw new BusinessException("This parcel was cancelled. Call the warehouse desk about it.");
            }
            if (s.status == ShipmentStatus.DELIVERED && s.deliveredAt != null
                && s.deliveredAt.plus(AFTER_DELIVERY).isBefore(clock.now())) {
                throw new BusinessException("This parcel was delivered more than 7 days ago. Call the warehouse desk about it.");
            }
            if (complaints.openExists(shipmentId)) {
                throw new BusinessException("You already have an open complaint about this parcel. We'll call you back.");
            }
            Complaint c = new Complaint();
            c.code = complaints.nextCode();
            c.shipmentId = s.id;
            c.warehouseId = s.originWarehouseId;
            c.category = category;
            c.message = text;
            c.callbackPhone = number;
            c.createdAt = clock.now();
            complaints.insert(c);
            audit.record("COMPLAINT_FILED", "SHIPMENT", shipmentId, c.code + " filed by the customer: " + category.label());
            notifications.notifyRole(Role.DISPATCHER, category.severity(), "Customer complaint " + c.code,
                category.label() + " · " + s.trackingNo + " · " + s.originName, "complaint:" + c.id);
            Events.publish(new Events.DeskChanged(s.originWarehouseId));
            return c;
        });
    }

    public Complaint take(long id) {
        return Db.tx(() -> {
            Complaint c = complaints.get(id);
            c.take(Session.username(), clock.now());
            complaints.update(c);
            audit.record("COMPLAINT_TAKEN", "SHIPMENT", c.shipmentId, c.code + " picked up");
            Events.publish(new Events.DeskChanged(c.warehouseId));
            return c;
        });
    }

    public Complaint sendToDispatch(long id, String note) {
        return Db.tx(() -> {
            Complaint c = complaints.get(id);
            c.sendToDispatch();
            complaints.update(c);
            String why = note == null || note.isBlank() ? null : note.strip();
            audit.record("COMPLAINT_TO_DISPATCH", "SHIPMENT", c.shipmentId, c.code + " sent to dispatch" + (why == null ? "" : ": " + why));
            notifications.notifyRole(Role.DISPATCHER, c.category.severity(), c.code + " needs dispatch",
                (why == null ? c.category.label() : why) + " · " + c.trackingNo, "complaint:" + c.id);
            Events.publish(new Events.DeskChanged(c.warehouseId));
            return c;
        });
    }

    public Complaint resolve(long id, String reply) {
        String text = reply == null ? "" : reply.strip();
        if (text.isEmpty()) {
            throw new BusinessException("Write a reply for the customer: it is shown on their tracking page");
        }
        if (text.length() > MESSAGE_MAX) {
            throw new BusinessException("Keep the reply to " + MESSAGE_MAX + " characters");
        }
        return Db.tx(() -> {
            Complaint c = complaints.get(id);
            c.resolve(Session.username(), text, clock.now());
            complaints.update(c);
            audit.record("COMPLAINT_RESOLVED", "SHIPMENT", c.shipmentId, c.code + " resolved: " + text);
            Events.publish(new Events.DeskChanged(c.warehouseId));
            return c;
        });
    }

    static String phoneNumber(String raw) {
        String digits = raw == null ? "" : raw.replaceAll("[\\s()-]", "");
        if (!digits.matches("\\+?\\d{10,13}")) {
            throw new BusinessException("Enter a phone number we can call you back on, for example 98765 43210");
        }
        return digits;
    }
}
