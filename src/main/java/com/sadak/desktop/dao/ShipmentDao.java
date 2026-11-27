package com.sadak.desktop.dao;

import com.sadak.desktop.core.NotFoundException;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

public class ShipmentDao {

    private static final String SELECT = """
        SELECT s.id, s.tracking_no, s.origin_warehouse_id, s.recipient_name, s.recipient_phone, s.dest_name, s.dest_address,
               s.dest_pin, s.dest_lat, s.dest_lng, s.weight_kg, s.deadline, s.status, s.trip_id, s.stop_id, s.delivered_at,
               s.failure_reason, s.attempts, s.was_delayed, s.customer_note, s.customer_note_at, s.created_at,
               w.name AS wh_name, w.code AS wh_code, t.code AS trip_code, st.eta AS stop_eta
        FROM shipments s
        JOIN warehouses w ON w.id = s.origin_warehouse_id
        LEFT JOIN trips t ON t.id = s.trip_id
        LEFT JOIN trip_stops st ON st.id = s.stop_id""";

    static Shipment map(ResultSet rs) throws SQLException {
        Shipment s = new Shipment();
        s.id = rs.getLong("id");
        s.trackingNo = rs.getString("tracking_no");
        s.originWarehouseId = rs.getLong("origin_warehouse_id");
        s.recipientName = rs.getString("recipient_name");
        s.recipientPhone = rs.getString("recipient_phone");
        s.destName = rs.getString("dest_name");
        s.destAddress = rs.getString("dest_address");
        s.destPin = rs.getString("dest_pin");
        s.destLat = rs.getDouble("dest_lat");
        s.destLng = rs.getDouble("dest_lng");
        s.weightKg = rs.getInt("weight_kg");
        s.deadline = Sql.instant(rs, "deadline");
        s.status = Sql.enumOf(ShipmentStatus.class, rs, "status");
        s.tripId = Sql.longOrNull(rs, "trip_id");
        s.stopId = Sql.longOrNull(rs, "stop_id");
        s.deliveredAt = Sql.instant(rs, "delivered_at");
        s.failureReason = rs.getString("failure_reason");
        s.attempts = rs.getInt("attempts");
        s.wasDelayed = rs.getBoolean("was_delayed");
        s.customerNote = rs.getString("customer_note");
        s.customerNoteAt = Sql.instant(rs, "customer_note_at");
        s.createdAt = Sql.instant(rs, "created_at");
        s.originName = rs.getString("wh_name");
        s.originCode = rs.getString("wh_code");
        s.tripCode = rs.getString("trip_code");
        s.stopEta = Sql.instant(rs, "stop_eta");
        return s;
    }

    public Optional<Shipment> find(long id) {
        return Sql.one(SELECT + " WHERE s.id = ?", ShipmentDao::map, id);
    }

    public Shipment get(long id) {
        return find(id).orElseThrow(() -> new NotFoundException("Shipment", id));
    }

    public Shipment lock(long id) {
        return Sql.one(SELECT + " WHERE s.id = ? FOR UPDATE", ShipmentDao::map, id)
            .orElseThrow(() -> new NotFoundException("Shipment", id));
    }

    public Optional<Shipment> byTracking(String trackingNo) {
        return Sql.one(SELECT + " WHERE s.tracking_no = ?", ShipmentDao::map, trackingNo);
    }

    public List<Shipment> byIds(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String in = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        return Sql.list(SELECT + " WHERE s.id IN (" + in + ") ORDER BY s.id FOR UPDATE", ShipmentDao::map);
    }

    public List<Shipment> byTrip(long tripId) {
        return Sql.list(SELECT + " WHERE s.trip_id = ? ORDER BY s.id", ShipmentDao::map, tripId);
    }

    public List<Shipment> byTripAndStatuses(long tripId, Collection<ShipmentStatus> statuses) {
        String in = statuses.stream().map(s -> "'" + s.name() + "'").collect(Collectors.joining(","));
        return Sql.list(SELECT + " WHERE s.trip_id = ? AND s.status IN (" + in + ") ORDER BY s.id", ShipmentDao::map, tripId);
    }

    public List<Shipment> byStop(long stopId) {
        return Sql.list(SELECT + " WHERE s.stop_id = ? ORDER BY s.id", ShipmentDao::map, stopId);
    }

    public List<Shipment> byStatus(ShipmentStatus status) {
        return Sql.list(SELECT + " WHERE s.status = ? ORDER BY s.deadline", ShipmentDao::map, status);
    }

    /** Waiting to be planned at one warehouse, earliest deadline first. */
    public List<Shipment> unplanned(long warehouseId) {
        return Sql.list(SELECT + " WHERE s.status = 'CREATED' AND s.origin_warehouse_id = ? ORDER BY s.deadline", ShipmentDao::map, warehouseId);
    }

    /** The shipments list with its filters. */
    public List<Shipment> search(String text, ShipmentStatus status, Long warehouseId, int limit) {
        StringBuilder sql = new StringBuilder(SELECT + " WHERE 1 = 1");
        List<Object> params = new ArrayList<>();
        if (text != null && !text.isBlank()) {
            sql.append(" AND (s.tracking_no LIKE ? OR s.dest_name LIKE ? OR s.recipient_name LIKE ? OR s.dest_pin = ?)");
            String like = "%" + text.trim() + "%";
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(text.trim());
        }
        if (status != null) {
            sql.append(" AND s.status = ?");
            params.add(status);
        }
        if (warehouseId != null) {
            sql.append(" AND s.origin_warehouse_id = ?");
            params.add(warehouseId);
        }
        sql.append(" ORDER BY s.created_at DESC, s.id DESC LIMIT ").append(limit);
        return Sql.list(sql.toString(), ShipmentDao::map, params.toArray());
    }

    public String nextTrackingNo() {
        return "FL" + Sql.nextValue("tracking");
    }

    public long insert(Shipment s) {
        s.id = Sql.insert("""
            INSERT INTO shipments (tracking_no, origin_warehouse_id, recipient_name, recipient_phone, dest_name, dest_address,
                                   dest_pin, dest_lat, dest_lng, weight_kg, deadline, status, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            s.trackingNo, s.originWarehouseId, s.recipientName, s.recipientPhone, s.destName, s.destAddress, s.destPin,
            s.destLat, s.destLng, s.weightKg, s.deadline, s.status, s.createdAt);
        return s.id;
    }

    public void update(Shipment s) {
        Sql.update("""
            UPDATE shipments SET deadline = ?, status = ?, trip_id = ?, stop_id = ?, delivered_at = ?, failure_reason = ?,
                   attempts = ?, was_delayed = ?, customer_note = ?, customer_note_at = ?
            WHERE id = ?""",
            s.deadline, s.status, s.tripId, s.stopId, s.deliveredAt, s.failureReason, s.attempts, s.wasDelayed,
            s.customerNote, s.customerNoteAt, s.id);
    }

    public void flagDelayed(long id) {
        Sql.update("UPDATE shipments SET was_delayed = TRUE WHERE id = ?", id);
    }
}
