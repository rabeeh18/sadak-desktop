package com.sadak.desktop.service;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.dao.WarehouseDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.Warehouse;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

public class ShipmentService {

    private final ShipmentDao shipments;
    private final WarehouseDao warehouses;
    private final Audit audit;
    private final SimClock clock;

    public ShipmentService(ShipmentDao shipments, WarehouseDao warehouses, Audit audit, SimClock clock) {
        this.shipments = shipments;
        this.warehouses = warehouses;
        this.audit = audit;
        this.clock = clock;
    }

    public record NewShipment(long warehouseId, String recipientName, String recipientPhone, String destName,
                              String destAddress, String destPin, double destLat, double destLng,
                              int weightKg, Instant deadline) {
    }

    public Shipment create(NewShipment req) {
        Instant now = clock.now();
        if (req.recipientName() == null || req.recipientName().isBlank()) {
            throw new BusinessException("Enter the recipient's name");
        }
        if (req.destName() == null || req.destName().isBlank() || req.destAddress() == null || req.destAddress().isBlank()) {
            throw new BusinessException("Enter where it goes: a name and an address");
        }
        if (req.weightKg() <= 0) {
            throw new BusinessException("Weight must be more than 0 kg");
        }
        if (req.destPin() == null || !req.destPin().matches("\\d{6}")) {
            throw new BusinessException("PIN code must be 6 digits");
        }
        if (req.deadline() == null || !req.deadline().isAfter(now)) {
            throw new BusinessException("The delivery deadline must be in the future");
        }
        return Db.tx(() -> {
            Warehouse origin = warehouses.get(req.warehouseId());
            Shipment s = new Shipment();
            s.trackingNo = shipments.nextTrackingNo();
            s.originWarehouseId = origin.id;
            s.recipientName = req.recipientName().trim();
            s.recipientPhone = req.recipientPhone() == null || req.recipientPhone().isBlank() ? null : req.recipientPhone().trim();
            s.destName = req.destName().trim();
            s.destAddress = req.destAddress().trim();
            s.destPin = req.destPin();
            s.destLat = req.destLat();
            s.destLng = req.destLng();
            s.weightKg = req.weightKg();
            s.deadline = req.deadline();
            s.createdAt = now;
            shipments.insert(s);
            audit.status(LogDao.SHIPMENT, s.id, null, ShipmentStatus.CREATED, "Booked");
            audit.record("SHIPMENT_CREATED", "SHIPMENT", s.id, "Shipment " + s.trackingNo + " booked for " + s.destName);
            return s;
        });
    }

    /** A failed parcel goes back to the queue for another attempt. */
    public void requeue(long shipmentId, String reason) {
        Db.tx(() -> {
            Shipment s = shipments.lock(shipmentId);
            ShipmentStatus old = s.transition(ShipmentStatus.CREATED);
            s.tripId = null;
            s.stopId = null;
            shipments.update(s);
            audit.status(LogDao.SHIPMENT, shipmentId, old, ShipmentStatus.CREATED, reason);
            audit.record("SHIPMENT_REQUEUED", "SHIPMENT", shipmentId, s.trackingNo + " re-queued for another attempt");
        });
    }

    public void cancel(long shipmentId, String reason) {
        Db.tx(() -> {
            Shipment s = shipments.lock(shipmentId);
            if (s.status != ShipmentStatus.CREATED && s.status != ShipmentStatus.FAILED) {
                throw new BusinessException("Only unplanned or failed shipments can be cancelled; remove it from its trip first");
            }
            ShipmentStatus old = s.transition(ShipmentStatus.CANCELLED);
            shipments.update(s);
            audit.status(LogDao.SHIPMENT, shipmentId, old, ShipmentStatus.CANCELLED, reason);
            audit.record("SHIPMENT_CANCELLED", "SHIPMENT", shipmentId, s.trackingNo + " cancelled"
                + (reason == null || reason.isBlank() ? "" : ": " + reason));
        });
    }

    /**
     * "Give customer a new time": each parcel that will be late gets a new promised time, its ETA rounded up to
     * the next quarter hour. Runs inside the incident's transaction.
     */
    public List<String> newPromisedTimes(long tripId, int lateFromMin) {
        List<String> changed = new ArrayList<>();
        for (Shipment s : shipments.byTrip(tripId)) {
            if (s.status.isFinal() || s.stopId == null || s.stopEta == null) {
                continue;
            }
            Instant eta = s.stopEta;
            if (Duration.between(s.deadline, eta).toMinutes() < lateFromMin) {
                continue;
            }
            ZonedDateTime local = eta.atZone(Fmt.ZONE).truncatedTo(ChronoUnit.MINUTES);
            int add = (15 - local.getMinute() % 15) % 15;
            Instant promised = local.plusMinutes(add == 0 ? 15 : add).toInstant();
            s.changeDeadline(promised);
            shipments.update(s);
            String time = Fmt.time(promised);
            audit.record("SHIPMENT_NEW_TIME", "SHIPMENT", s.id, s.trackingNo + " customer given a new time: " + time);
            changed.add(s.trackingNo + " now due " + time);
        }
        return changed;
    }
}
