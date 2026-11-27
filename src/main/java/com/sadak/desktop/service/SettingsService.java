package com.sadak.desktop.service;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.dao.SettingsDao;
import com.sadak.desktop.db.Db;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** Cached system settings and risk rules; changes are written through to MySQL and audited. */
public class SettingsService {

    public record RuleSnapshot(String code, String label, int points, Double threshold, String unit, boolean enabled) {
    }

    private final SettingsDao dao;
    private final LogDao log;
    private final SimClock clock;
    private final Map<String, String> settings = new ConcurrentHashMap<>();
    private volatile Map<String, RuleSnapshot> rules = Map.of();

    public SettingsService(SettingsDao dao, LogDao log, SimClock clock) {
        this.dao = dao;
        this.log = log;
        this.clock = clock;
    }

    public void reload() {
        Db.read(() -> {
            settings.clear();
            dao.settings().forEach(s -> settings.put(s.key(), s.value()));
            rules = dao.rules().stream().collect(Collectors.toUnmodifiableMap(SettingsDao.Rule::code,
                r -> new RuleSnapshot(r.code(), r.label(), r.points(), r.threshold(), r.unit(), r.enabled())));
            return null;
        });
    }

    public String get(String key) {
        if (settings.isEmpty()) {
            reload();
        }
        String value = settings.get(key);
        if (value == null) {
            throw new IllegalStateException("Missing system setting " + key);
        }
        return value;
    }

    public int getInt(String key) {
        return Integer.parseInt(get(key).trim());
    }

    public double getDouble(String key) {
        return Double.parseDouble(get(key).trim());
    }

    public boolean getBoolean(String key) {
        return Boolean.parseBoolean(get(key).trim());
    }

    public RuleSnapshot rule(String code) {
        if (rules.isEmpty()) {
            reload();
        }
        RuleSnapshot rule = rules.get(code);
        if (rule == null) {
            throw new IllegalStateException("Missing risk rule " + code);
        }
        return rule;
    }

    /** Internal values such as the saved simulation clock: not audited. */
    public void writeInternal(String key, String value) {
        Db.tx(() -> dao.updateSetting(key, value, Session.SYSTEM, Instant.now()));
        settings.put(key, value);
    }

    public void updateSetting(String key, String value) {
        String old = get(key);
        if (old.equals(value)) {
            return;
        }
        Db.tx(() -> {
            dao.updateSetting(key, value, Session.username(), clock.now());
            log.audit(Session.username(), "SETTING_CHANGED", "SETTING", key, key + ": " + old + " → " + value, clock.now());
        });
        settings.put(key, value);
    }

    public void updateRule(String code, int points, Double threshold, boolean enabled) {
        if (points < 0 || points > 100) {
            throw new BusinessException("Points must be between 0 and 100");
        }
        RuleSnapshot rule = rule(code);
        if (rule.points() == points && Objects.equals(rule.threshold(), threshold) && rule.enabled() == enabled) {
            return;
        }
        Db.tx(() -> {
            dao.updateRule(code, points, threshold, enabled, Session.username(), clock.now());
            log.audit(Session.username(), "RISK_RULE_CHANGED", "RISK_RULE", code, "Risk rule " + rule.label() + " changed", clock.now());
        });
        reload();
    }
}
