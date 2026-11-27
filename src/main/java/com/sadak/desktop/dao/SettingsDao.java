package com.sadak.desktop.dao;

import com.sadak.desktop.db.Sql;

import java.time.Instant;
import java.util.List;

/** Tunable risk rules and system settings. */
public class SettingsDao {

    public record Rule(String code, String label, String description, int points, Double threshold, String unit,
                       boolean enabled, int sortOrder) {
    }

    public record Setting(String key, String value, String label, String description) {
    }

    public List<Rule> rules() {
        return Sql.list("SELECT code, label, description, points, threshold, unit, enabled, sort_order FROM risk_rules ORDER BY sort_order",
            rs -> new Rule(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4), Sql.doubleOrNull(rs, "threshold"),
                rs.getString(6), rs.getBoolean(7), rs.getInt(8)));
    }

    public List<Setting> settings() {
        return Sql.list("SELECT setting_key, value, label, description FROM system_settings ORDER BY setting_key",
            rs -> new Setting(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)));
    }

    public void updateSetting(String key, String value, String by, Instant at) {
        Sql.update("UPDATE system_settings SET value = ?, updated_by = ?, updated_at = ? WHERE setting_key = ?", value, by, at, key);
    }

    public void updateRule(String code, int points, Double threshold, boolean enabled, String by, Instant at) {
        Sql.update("UPDATE risk_rules SET points = ?, threshold = ?, enabled = ?, updated_by = ?, updated_at = ? WHERE code = ?",
            points, threshold, enabled, by, at, code);
    }
}
