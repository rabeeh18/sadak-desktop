package com.sadak.desktop.db;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** MySQL error codes are turned into kinds the screens and the retry logic understand. */
class DataExceptionTest {

    private static DataException wrap(int code) {
        return DataException.wrap(new SQLException("test", "HY000", code));
    }

    @Test
    void duplicateKeyIsRecognised() {
        DataException e = wrap(1062);
        assertEquals(DataException.Kind.DUPLICATE_KEY, e.kind());
        assertTrue(e.isDuplicateKey());
        assertFalse(e.retryable());
    }

    @Test
    void deadlocksAndLockTimeoutsAreRetried() {
        assertEquals(DataException.Kind.DEADLOCK, wrap(1213).kind());
        assertTrue(wrap(1213).retryable());
        assertEquals(DataException.Kind.LOCK_TIMEOUT, wrap(1205).kind());
        assertTrue(wrap(1205).retryable());
    }

    @Test
    void checkAndForeignKeyViolationsAreConstraints() {
        assertEquals(DataException.Kind.CONSTRAINT, wrap(3819).kind());
        assertEquals(DataException.Kind.CONSTRAINT, wrap(1452).kind());
        assertEquals(DataException.Kind.OTHER, wrap(1146).kind());
    }

    @Test
    void lostUpdateIsAnOptimisticLockFailure() {
        DataException e = DataException.optimisticLock("Trip TR-1");
        assertEquals(DataException.Kind.OPTIMISTIC_LOCK, e.kind());
        assertTrue(e.getMessage().startsWith("Trip TR-1"));
    }
}
