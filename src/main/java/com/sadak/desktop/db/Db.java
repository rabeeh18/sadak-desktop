package com.sadak.desktop.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * JDBC access: a small connection pool built on {@link DriverManager}, and transactions.
 *
 * <p>{@code Db.tx(work)} runs {@code work} in a transaction ({@code setAutoCommit(false)}, then
 * {@code commit()} or {@code rollback()}). A nested {@code tx} joins the outer one; {@code Db.newTx}
 * always starts its own, suspending the outer one, like REQUIRES_NEW. Work registered with
 * {@link #afterCommit(Runnable)} runs only once the data is committed, so listeners never see
 * changes that might still roll back. Deadlocks and lock timeouts are retried a few times.</p>
 */
public final class Db {

    private static final Logger log = Logger.getLogger(Db.class.getName());

    /** Work done with the current transaction's connection. */
    @FunctionalInterface
    public interface Work<T> {
        T run() throws SQLException;
    }

    @FunctionalInterface
    public interface VoidWork {
        void run() throws SQLException;
    }

    private static final class Scope {
        final Connection connection;
        final List<Runnable> afterCommit = new ArrayList<>();

        Scope(Connection connection) {
            this.connection = connection;
        }
    }

    private static final ThreadLocal<Deque<Scope>> SCOPES = ThreadLocal.withInitial(ArrayDeque::new);

    private static String url;
    private static String user;
    private static String password;
    private static BlockingQueue<Connection> pool;

    private Db() {
    }

    public static void init(AppConfig config) throws SQLException {
        url = config.get("db.url");
        user = config.get("db.user");
        password = config.get("db.password");
        // Background jobs and the screens share the pool; fewer than 12 makes screens wait behind monitoring.
        int size = Math.max(12, config.getInt("db.pool-size"));
        pool = new ArrayBlockingQueue<>(size);
        for (int i = 0; i < size; i++) {
            pool.add(open());
        }
        log.info("Connected to " + url.replaceAll("\\?.*", "") + " with " + size + " pooled connections");
    }

    private static Connection open() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    /** True when the database answers; used by the start-up screen. */
    public static boolean ping(AppConfig config) {
        try (Connection c = DriverManager.getConnection(config.get("db.url"), config.get("db.user"), config.get("db.password"))) {
            return c.isValid(2);
        } catch (SQLException e) {
            return false;
        }
    }

    private static Connection borrow() throws SQLException {
        try {
            Connection c = pool.poll(15, TimeUnit.SECONDS);
            if (c == null) {
                throw new SQLException("No database connection free after 15 s");
            }
            if (!c.isValid(1)) {
                closeQuietly(c);
                c = open();
            }
            return c;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for a connection", e);
        }
    }

    private static void giveBack(Connection c) {
        try {
            if (!c.getAutoCommit()) {
                c.setAutoCommit(true);
            }
            pool.offer(c);
        } catch (SQLException e) {
            closeQuietly(c);
            try {
                pool.offer(open());
            } catch (SQLException again) {
                log.log(Level.WARNING, "Could not replace a broken connection", again);
            }
        }
    }

    private static void closeQuietly(Connection c) {
        try {
            c.close();
        } catch (SQLException ignored) {
            // already broken
        }
    }

    /** The connection of the transaction running on this thread. */
    public static Connection conn() {
        Scope scope = SCOPES.get().peek();
        if (scope == null) {
            throw new IllegalStateException("No transaction is open on this thread; wrap the call in Db.tx or Db.read");
        }
        return scope.connection;
    }

    public static boolean inTransaction() {
        return !SCOPES.get().isEmpty();
    }

    /** Runs in the current transaction, or starts one. */
    public static <T> T tx(Work<T> work) {
        if (inTransaction()) {
            try {
                return work.run();
            } catch (SQLException e) {
                throw DataException.wrap(e);
            }
        }
        return newTx(work);
    }

    public static void tx(VoidWork work) {
        tx(() -> {
            work.run();
            return null;
        });
    }

    /** Reads use the same machinery; MySQL gives a consistent snapshot inside the transaction. */
    public static <T> T read(Work<T> work) {
        return tx(work);
    }

    public static void newTxVoid(VoidWork work) {
        newTx(() -> {
            work.run();
            return null;
        });
    }

    /** Always a transaction of its own, committed independently of any outer one. */
    public static <T> T newTx(Work<T> work) {
        DataException last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            Connection c;
            try {
                c = borrow();
            } catch (SQLException e) {
                throw DataException.wrap(e);
            }
            Scope scope = new Scope(c);
            SCOPES.get().push(scope);
            try {
                c.setAutoCommit(false);
                T result = work.run();
                c.commit();
                SCOPES.get().pop();
                giveBack(c);
                for (Runnable r : scope.afterCommit) {
                    try {
                        r.run();
                    } catch (RuntimeException e) {
                        log.log(Level.WARNING, "After-commit action failed", e);
                    }
                }
                return result;
            } catch (SQLException | RuntimeException e) {
                try {
                    c.rollback();
                } catch (SQLException rollbackFailed) {
                    log.log(Level.FINE, "Rollback failed", rollbackFailed);
                }
                SCOPES.get().pop();
                giveBack(c);
                DataException wrapped = e instanceof SQLException sql ? DataException.wrap(sql) : null;
                if (wrapped != null && wrapped.retryable()) {
                    last = wrapped;
                    sleepBeforeRetry(attempt);
                    continue;
                }
                if (e instanceof DataException de && de.retryable()) {
                    last = de;
                    sleepBeforeRetry(attempt);
                    continue;
                }
                if (wrapped != null) {
                    throw wrapped;
                }
                throw (RuntimeException) e;
            }
        }
        throw last;
    }

    private static void sleepBeforeRetry(int attempt) {
        try {
            Thread.sleep(20L * (attempt + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Runs after the current transaction commits, or now if there is none. */
    public static void afterCommit(Runnable action) {
        Scope scope = SCOPES.get().peek();
        if (scope == null) {
            action.run();
        } else {
            scope.afterCommit.add(action);
        }
    }

    public static void shutdown() {
        if (pool != null) {
            pool.forEach(Db::closeQuietly);
            pool.clear();
        }
    }
}
