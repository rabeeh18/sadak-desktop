package com.sadak.desktop.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/** Creates the tables from schema.sql when the database is empty, and drops them for a demo reset. */
public final class SchemaManager {

    private static final Logger log = Logger.getLogger(SchemaManager.class.getName());

    private static final List<String> TABLES_IN_DROP_ORDER = List.of(
        "complaints", "audit_log", "notifications", "incident_actions", "incidents", "sla_breach_events",
        "risk_evaluations", "status_history", "vehicle_locations", "delivery_proofs", "shipments",
        "trip_assignments", "trip_stops", "route_versions", "trips", "maintenance_records", "drivers",
        "vehicles", "users", "warehouses", "system_settings", "risk_rules", "code_sequences");

    private SchemaManager() {
    }

    /** Returns true when the schema was created now (an empty database). */
    public static boolean ensureSchema() {
        return Db.tx(() -> {
            long tables = Sql.count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'trips'");
            if (tables > 0) {
                return false;
            }
            for (String statement : statements()) {
                Sql.execute(statement);
            }
            log.info("Database schema created");
            return true;
        });
    }

    /** Drops every table and builds them again: the demo starts over. */
    public static void recreate() {
        Db.tx(() -> {
            Sql.execute("SET FOREIGN_KEY_CHECKS = 0");
            for (String table : TABLES_IN_DROP_ORDER) {
                Sql.execute("DROP TABLE IF EXISTS " + table);
            }
            Sql.execute("SET FOREIGN_KEY_CHECKS = 1");
            for (String statement : statements()) {
                Sql.execute(statement);
            }
        });
    }

    /** schema.sql split into statements; comments and blank lines are dropped. */
    static List<String> statements() {
        String text;
        try (InputStream in = SchemaManager.class.getResourceAsStream("/com/sadak/desktop/db/schema.sql")) {
            if (in == null) {
                throw new IllegalStateException("schema.sql is missing from the application");
            }
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read schema.sql", e);
        }
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : text.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("--") || trimmed.isEmpty()) {
                continue;
            }
            int comment = line.indexOf(" -- ");
            current.append(comment >= 0 && !line.contains("'") ? line.substring(0, comment) : line).append('\n');
            if (trimmed.endsWith(";")) {
                String statement = current.toString().trim();
                out.add(statement.substring(0, statement.length() - 1));
                current.setLength(0);
            }
        }
        return out;
    }
}
