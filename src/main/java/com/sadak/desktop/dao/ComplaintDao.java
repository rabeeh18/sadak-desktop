package com.sadak.desktop.dao;

import com.sadak.desktop.core.NotFoundException;
import com.sadak.desktop.db.DataException;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Complaint;
import com.sadak.desktop.model.ComplaintCategory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

public class ComplaintDao {

    private static final String SELECT = """
        SELECT c.id, c.code, c.shipment_id, c.warehouse_id, c.category, c.message, c.callback_phone, c.status, c.created_at,
               c.handled_by, c.taken_at, c.sent_to_dispatch, c.reply, c.resolved_at, c.version,
               s.tracking_no, s.dest_name, w.name AS wh_name
        FROM complaints c JOIN shipments s ON s.id = c.shipment_id JOIN warehouses w ON w.id = c.warehouse_id""";

    static Complaint map(ResultSet rs) throws SQLException {
        Complaint c = new Complaint();
        c.id = rs.getLong("id");
        c.code = rs.getString("code");
        c.shipmentId = rs.getLong("shipment_id");
        c.warehouseId = rs.getLong("warehouse_id");
        c.category = Sql.enumOf(ComplaintCategory.class, rs, "category");
        c.message = rs.getString("message");
        c.callbackPhone = rs.getString("callback_phone");
        c.status = Sql.enumOf(Complaint.Status.class, rs, "status");
        c.createdAt = Sql.instant(rs, "created_at");
        c.handledBy = rs.getString("handled_by");
        c.takenAt = Sql.instant(rs, "taken_at");
        c.sentToDispatch = rs.getBoolean("sent_to_dispatch");
        c.reply = rs.getString("reply");
        c.resolvedAt = Sql.instant(rs, "resolved_at");
        c.version = rs.getInt("version");
        c.trackingNo = rs.getString("tracking_no");
        c.destName = rs.getString("dest_name");
        c.warehouseName = rs.getString("wh_name");
        return c;
    }

    public Optional<Complaint> find(long id) {
        return Sql.one(SELECT + " WHERE c.id = ?", ComplaintDao::map, id);
    }

    public Complaint get(long id) {
        return find(id).orElseThrow(() -> new NotFoundException("Complaint", id));
    }

    public List<Complaint> forShipment(long shipmentId) {
        return Sql.list(SELECT + " WHERE c.shipment_id = ? ORDER BY c.created_at DESC", ComplaintDao::map, shipmentId);
    }

    /** Open first (newest first), then recently resolved. */
    public List<Complaint> forWarehouse(Long warehouseId, int limit) {
        String where = warehouseId == null ? "" : " WHERE c.warehouse_id = " + warehouseId;
        return Sql.list(SELECT + where + " ORDER BY c.status = 'RESOLVED', c.created_at DESC LIMIT " + limit, ComplaintDao::map);
    }

    public List<Complaint> sentToDispatch(int limit) {
        return Sql.list(SELECT + " WHERE c.sent_to_dispatch ORDER BY c.status = 'RESOLVED', c.created_at DESC LIMIT " + limit, ComplaintDao::map);
    }

    public long countOpen(Long warehouseId) {
        return warehouseId == null
            ? Sql.count("SELECT COUNT(*) FROM complaints WHERE status <> 'RESOLVED'")
            : Sql.count("SELECT COUNT(*) FROM complaints WHERE status <> 'RESOLVED' AND warehouse_id = ?", warehouseId);
    }

    public boolean openExists(long shipmentId) {
        return Sql.count("SELECT COUNT(*) FROM complaints WHERE shipment_id = ? AND status <> 'RESOLVED'", shipmentId) > 0;
    }

    public String nextCode() {
        return "SR-" + String.format("%04d", Sql.nextValue("complaint"));
    }

    public long insert(Complaint c) {
        c.id = Sql.insert("""
            INSERT INTO complaints (code, shipment_id, warehouse_id, category, message, callback_phone, status, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
            c.code, c.shipmentId, c.warehouseId, c.category, c.message, c.callbackPhone, c.status, c.createdAt);
        return c.id;
    }

    public void update(Complaint c) {
        int rows = Sql.update("""
            UPDATE complaints SET status = ?, handled_by = ?, taken_at = ?, sent_to_dispatch = ?, reply = ?, resolved_at = ?,
                   version = version + 1
            WHERE id = ? AND version = ?""",
            c.status, c.handledBy, c.takenAt, c.sentToDispatch, c.reply, c.resolvedAt, c.id, c.version);
        if (rows == 0) {
            throw DataException.optimisticLock("Complaint " + c.code);
        }
        c.version++;
    }
}
