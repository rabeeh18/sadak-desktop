package com.sadak.desktop.db;

import com.sadak.desktop.dao.DriverDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.dao.VehicleDao;
import com.sadak.desktop.dao.WarehouseDao;
import com.sadak.desktop.model.Trip;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JDBC against a real MySQL: the rules the schema enforces, transactions, optimistic locking and the code
 * sequences. Runs in its own database {@code sadak_test} (never the demo's), and is skipped when MySQL is not
 * running.
 */
class JdbcIT {

    private static final String SERVER = "jdbc:mysql://localhost:3306/";
    private static final String OPTIONS = "?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8";
    private static final Instant NOW = Instant.parse("2026-12-01T05:00:00Z");

    private long warehouse;
    private long vehicle;
    private long driver;

    @BeforeAll
    static void createTestDatabase() throws Exception {
        String root = System.getProperty("test.db.root-password", "sadak-root-local");
        try (Connection c = DriverManager.getConnection(SERVER + OPTIONS, "root", root); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE IF NOT EXISTS sadak_test");
            s.execute("GRANT ALL ON sadak_test.* TO 'sadak'@'%'");
        } catch (Exception e) {
            Assumptions.abort("MySQL is not running: " + e.getMessage());
        }
        System.setProperty("sadak.db.url", SERVER + "sadak_test" + OPTIONS);
        Db.init(AppConfig.load());
        SchemaManager.recreate();
    }

    @AfterAll
    static void close() {
        Db.shutdown();
        System.clearProperty("sadak.db.url");
    }

    @BeforeEach
    void freshFleet() {
        Db.tx(() -> {
            Sql.execute("SET FOREIGN_KEY_CHECKS = 0");
            for (String t : List.of("incidents", "trips", "drivers", "vehicles", "warehouses")) {
                Sql.execute("DELETE FROM " + t);
            }
            Sql.execute("SET FOREIGN_KEY_CHECKS = 1");
            warehouse = Sql.insert("INSERT INTO warehouses (code, name, city, address, lat, lng) VALUES (?, ?, ?, ?, ?, ?)",
                "LDH", "Ludhiana DC", "Ludhiana", "Focal Point", 30.90, 75.85);
            vehicle = Sql.insert("INSERT INTO vehicles (registration, type, capacity_kg, home_warehouse_id) VALUES (?, ?, ?, ?)",
                "PB 10 AB 1234", "Tata 407", 2500, warehouse);
            driver = Sql.insert("INSERT INTO drivers (full_name, phone, license_number, license_expiry, home_warehouse_id) VALUES (?, ?, ?, ?, ?)",
                "Test Driver", "+91 98140 00000", "PB10 2020 0000001", LocalDate.of(2030, 1, 1), warehouse);
        });
    }

    private long trip(String code, String status) {
        return Db.tx(() -> Sql.insert("INSERT INTO trips (code, warehouse_id, vehicle_id, driver_id, status, planned_start) VALUES (?, ?, ?, ?, ?, ?)",
            code, warehouse, vehicle, driver, status, NOW));
    }

    private long incident(String code, long tripId, String status) {
        return Db.tx(() -> Sql.insert("""
            INSERT INTO incidents (code, type, severity, status, trip_id, title, detected_at, last_detected_at)
            VALUES (?, 'BREAKDOWN', 'HIGH', ?, ?, 'Breakdown', ?, ?)""", code, status, tripId, NOW, NOW));
    }

    @Test
    void onlyOneOpenIncidentPerTripAndType() {
        long t = trip("TR-1", "IN_PROGRESS");
        long first = incident("INC-1", t, "DETECTED");
        DataException e = assertThrows(DataException.class, () -> incident("INC-2", t, "DETECTED"));
        assertTrue(e.isDuplicateKey(), "the unique index on the generated open_key column refuses a second open incident");
        Db.tx(() -> Sql.update("UPDATE incidents SET status = 'RESOLVED' WHERE id = ?", first));
        incident("INC-3", t, "DETECTED");
        assertEquals(2, Db.read(() -> Sql.count("SELECT COUNT(*) FROM incidents WHERE trip_id = ?", t)));
    }

    @Test
    void aVehicleIsOnOneLiveTripAtATime() {
        trip("TR-1", "IN_PROGRESS");
        DataException e = assertThrows(DataException.class, () -> trip("TR-2", "PLANNED"));
        assertTrue(e.isDuplicateKey());
        trip("TR-3", "COMPLETED");
    }

    @Test
    void checkConstraintRefusesAnUnknownStatus() {
        DataException e = assertThrows(DataException.class, () -> trip("TR-1", "LOST"));
        assertEquals(DataException.Kind.CONSTRAINT, e.kind());
    }

    @Test
    void aFailedTransactionLeavesNothingBehind() {
        AtomicBoolean announced = new AtomicBoolean();
        assertThrows(IllegalStateException.class, () -> Db.tx(() -> {
            Sql.insert("INSERT INTO warehouses (code, name, city, address, lat, lng) VALUES ('ASR', 'Amritsar Hub', 'Amritsar', 'GT Road', 31.6, 74.9)");
            Db.afterCommit(() -> announced.set(true));
            throw new IllegalStateException("something went wrong half way");
        }));
        assertEquals(0, Db.read(() -> Sql.count("SELECT COUNT(*) FROM warehouses WHERE code = 'ASR'")));
        assertFalse(announced.get(), "after-commit events are dropped when the transaction rolls back");
    }

    @Test
    void lostUpdatesAreRefusedByTheVersionColumn() {
        long id = trip("TR-1", "PLANNED");
        TripDao trips = new TripDao(new WarehouseDao(), new VehicleDao(), new DriverDao());
        Trip mine = Db.read(() -> trips.find(id).orElseThrow());
        Trip theirs = Db.read(() -> trips.find(id).orElseThrow());
        theirs.delayAdjustMin = 10;
        Db.tx(() -> trips.update(theirs));
        mine.delayAdjustMin = 20;
        DataException e = assertThrows(DataException.class, () -> Db.tx(() -> trips.update(mine)));
        assertEquals(DataException.Kind.OPTIMISTIC_LOCK, e.kind());
        assertEquals(10, Db.read(() -> trips.find(id).orElseThrow()).delayAdjustMin);
    }

    @Test
    void codeSequencesNeverHandOutTheSameNumberTwice() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            Callable<List<Long>> work = () -> {
                List<Long> got = new java.util.ArrayList<>();
                for (int i = 0; i < 25; i++) {
                    got.add(Db.tx(() -> Sql.nextValue("tracking")));
                }
                return got;
            };
            Set<Long> all = new HashSet<>();
            for (Future<List<Long>> f : pool.invokeAll(java.util.Collections.nCopies(8, work))) {
                all.addAll(f.get());
            }
            assertEquals(200, all.size(), "8 threads x 25 numbers, all different");
        } finally {
            pool.shutdown();
        }
    }
}
