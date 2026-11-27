package com.sadak.desktop.db;

import java.sql.SQLException;

/** A database error, with the MySQL cases the services react to. */
public class DataException extends RuntimeException {

    public enum Kind { DUPLICATE_KEY, DEADLOCK, LOCK_TIMEOUT, OPTIMISTIC_LOCK, CONSTRAINT, OTHER }

    private final Kind kind;

    public DataException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public static DataException wrap(SQLException e) {
        int code = e.getErrorCode();
        Kind kind = switch (code) {
            case 1062 -> Kind.DUPLICATE_KEY;          // ER_DUP_ENTRY: a unique index refused the row
            case 1213 -> Kind.DEADLOCK;               // ER_LOCK_DEADLOCK
            case 1205 -> Kind.LOCK_TIMEOUT;           // ER_LOCK_WAIT_TIMEOUT
            case 3819, 1451, 1452 -> Kind.CONSTRAINT; // check constraint, foreign key
            default -> Kind.OTHER;
        };
        return new DataException(kind, e.getMessage(), e);
    }

    public static DataException optimisticLock(String what) {
        return new DataException(Kind.OPTIMISTIC_LOCK, what + " was changed by someone else; try again", null);
    }

    public Kind kind() {
        return kind;
    }

    /** Deadlocks, lock timeouts and lost optimistic races are worth one more try. */
    public boolean retryable() {
        return kind == Kind.DEADLOCK || kind == Kind.LOCK_TIMEOUT || kind == Kind.OPTIMISTIC_LOCK;
    }

    public boolean isDuplicateKey() {
        return kind == Kind.DUPLICATE_KEY;
    }
}
