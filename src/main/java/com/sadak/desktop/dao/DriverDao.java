package com.sadak.desktop.dao;

import com.sadak.desktop.core.NotFoundException;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.DriverStatus;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

public class DriverDao {

    private static final String SELECT = """
        SELECT d.id, d.user_id, d.full_name, d.phone, d.license_number, d.license_expiry, d.home_warehouse_id, d.status,
               w.name AS wh_name, w.city AS wh_city
        FROM drivers d JOIN warehouses w ON w.id = d.home_warehouse_id""";

    static Driver map(ResultSet rs) throws SQLException {
        Driver d = new Driver();
        d.id = rs.getLong("id");
        d.userId = Sql.longOrNull(rs, "user_id");
        d.fullName = rs.getString("full_name");
        d.phone = rs.getString("phone");
        d.licenseNumber = rs.getString("license_number");
        d.licenseExpiry = Sql.date(rs, "license_expiry");
        d.homeWarehouseId = rs.getLong("home_warehouse_id");
        d.status = Sql.enumOf(DriverStatus.class, rs, "status");
        d.homeWarehouseName = rs.getString("wh_name");
        d.homeCity = rs.getString("wh_city");
        return d;
    }

    public List<Driver> all() {
        return Sql.list(SELECT + " ORDER BY d.full_name", DriverDao::map);
    }

    public Optional<Driver> find(long id) {
        return Sql.one(SELECT + " WHERE d.id = ?", DriverDao::map, id);
    }

    public Driver get(long id) {
        return find(id).orElseThrow(() -> new NotFoundException("Driver", id));
    }

    /** Pessimistic row lock, as for vehicles. */
    public Driver lock(long id) {
        return Sql.one(SELECT + " WHERE d.id = ? FOR UPDATE", DriverDao::map, id)
            .orElseThrow(() -> new NotFoundException("Driver", id));
    }

    public List<Driver> byStatus(DriverStatus status) {
        return Sql.list(SELECT + " WHERE d.status = ? ORDER BY d.full_name", DriverDao::map, status);
    }

    public Optional<Driver> byUser(long userId) {
        return Sql.one(SELECT + " WHERE d.user_id = ?", DriverDao::map, userId);
    }

    public Optional<Driver> byName(String fullName) {
        return Sql.one(SELECT + " WHERE d.full_name = ?", DriverDao::map, fullName);
    }

    public boolean licenseExists(String license) {
        return Sql.count("SELECT COUNT(*) FROM drivers WHERE license_number = ?", license) > 0;
    }

    public long insert(Driver d) {
        d.id = Sql.insert("INSERT INTO drivers (user_id, full_name, phone, license_number, license_expiry, home_warehouse_id, status) VALUES (?, ?, ?, ?, ?, ?, ?)",
            d.userId, d.fullName, d.phone, d.licenseNumber, d.licenseExpiry, d.homeWarehouseId, d.status);
        return d.id;
    }

    public void update(Driver d) {
        Sql.update("UPDATE drivers SET user_id = ?, full_name = ?, phone = ?, license_number = ?, license_expiry = ?, home_warehouse_id = ?, status = ? WHERE id = ?",
            d.userId, d.fullName, d.phone, d.licenseNumber, d.licenseExpiry, d.homeWarehouseId, d.status, d.id);
    }

    public void setStatus(long id, DriverStatus status) {
        Sql.update("UPDATE drivers SET status = ? WHERE id = ?", status, id);
    }
}
