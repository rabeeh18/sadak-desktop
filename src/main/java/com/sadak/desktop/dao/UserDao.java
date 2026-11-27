package com.sadak.desktop.dao;

import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Role;
import com.sadak.desktop.model.User;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

public class UserDao {

    private static final String SELECT = """
        SELECT u.id, u.username, u.email, u.full_name, u.role, u.warehouse_id, w.name AS wh_name, d.id AS driver_id
        FROM users u LEFT JOIN warehouses w ON w.id = u.warehouse_id LEFT JOIN drivers d ON d.user_id = u.id""";

    static User map(ResultSet rs) throws SQLException {
        User u = new User();
        u.id = rs.getLong("id");
        u.username = rs.getString("username");
        u.email = rs.getString("email");
        u.fullName = rs.getString("full_name");
        u.role = Sql.enumOf(Role.class, rs, "role");
        u.warehouseId = Sql.longOrNull(rs, "warehouse_id");
        u.warehouseName = rs.getString("wh_name");
        u.driverId = Sql.longOrNull(rs, "driver_id");
        return u;
    }

    public Optional<User> byUsername(String username) {
        return Sql.one(SELECT + " WHERE u.username = ?", UserDao::map, username);
    }

    public Optional<User> find(long id) {
        return Sql.one(SELECT + " WHERE u.id = ?", UserDao::map, id);
    }

    public Optional<User> firstForWarehouse(long warehouseId) {
        return Sql.one(SELECT + " WHERE u.warehouse_id = ? ORDER BY u.id LIMIT 1", UserDao::map, warehouseId);
    }

    public List<User> withRole(Role role) {
        return Sql.list(SELECT + " WHERE u.role = ? AND u.enabled", UserDao::map, role);
    }

    public long insert(User u) {
        u.id = Sql.insert("INSERT INTO users (username, email, full_name, role, warehouse_id) VALUES (?, ?, ?, ?, ?)",
            u.username, u.email, u.fullName, u.role, u.warehouseId);
        return u.id;
    }
}
