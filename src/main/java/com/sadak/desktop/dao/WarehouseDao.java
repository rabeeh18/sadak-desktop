package com.sadak.desktop.dao;

import com.sadak.desktop.core.NotFoundException;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Warehouse;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Data access for warehouses (DAO pattern: all SQL for one table lives here). */
public class WarehouseDao {

    private static final String SELECT = "SELECT id, code, name, city, address, lat, lng, active, desk_phone, desk_opens, desk_closes FROM warehouses";

    static Warehouse map(ResultSet rs) throws SQLException {
        Warehouse w = new Warehouse();
        w.id = rs.getLong("id");
        w.code = rs.getString("code");
        w.name = rs.getString("name");
        w.city = rs.getString("city");
        w.address = rs.getString("address");
        w.lat = rs.getDouble("lat");
        w.lng = rs.getDouble("lng");
        w.active = rs.getBoolean("active");
        w.deskPhone = rs.getString("desk_phone");
        w.deskOpens = Sql.time(rs, "desk_opens");
        w.deskCloses = Sql.time(rs, "desk_closes");
        return w;
    }

    public List<Warehouse> all() {
        return Sql.list(SELECT + " ORDER BY name", WarehouseDao::map);
    }

    public List<Warehouse> active() {
        return Sql.list(SELECT + " WHERE active ORDER BY name", WarehouseDao::map);
    }

    public Optional<Warehouse> find(long id) {
        return Sql.one(SELECT + " WHERE id = ?", WarehouseDao::map, id);
    }

    public Warehouse get(long id) {
        return find(id).orElseThrow(() -> new NotFoundException("Warehouse", id));
    }

    public Optional<Warehouse> byCode(String code) {
        return Sql.one(SELECT + " WHERE code = ?", WarehouseDao::map, code);
    }

    public long count() {
        return Sql.count("SELECT COUNT(*) FROM warehouses");
    }

    public long insert(Warehouse w) {
        w.id = Sql.insert("INSERT INTO warehouses (code, name, city, address, lat, lng, active) VALUES (?, ?, ?, ?, ?, ?, ?)",
            w.code, w.name, w.city, w.address, w.lat, w.lng, w.active);
        return w.id;
    }

    public void update(Warehouse w) {
        Sql.update("UPDATE warehouses SET name = ?, city = ?, address = ?, lat = ?, lng = ?, active = ?, desk_phone = ?, desk_opens = ?, desk_closes = ? WHERE id = ?",
            w.name, w.city, w.address, w.lat, w.lng, w.active, w.deskPhone, w.deskOpens, w.deskCloses, w.id);
    }
}
