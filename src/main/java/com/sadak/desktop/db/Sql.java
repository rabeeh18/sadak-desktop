package com.sadak.desktop.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Thin helpers over {@link PreparedStatement} and {@link ResultSet}. Every statement is parameterised.
 * Instants are stored as UTC in DATETIME(3) columns.
 */
public final class Sql {

    /** Maps the current row of a result set to an object. */
    @FunctionalInterface
    public interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    private Sql() {
    }

    public static <T> List<T> list(String sql, RowMapper<T> mapper, Object... params) {
        try (PreparedStatement ps = prepare(Db.conn(), sql, params); ResultSet rs = ps.executeQuery()) {
            List<T> out = new ArrayList<>();
            while (rs.next()) {
                out.add(mapper.map(rs));
            }
            return out;
        } catch (SQLException e) {
            throw DataException.wrap(e);
        }
    }

    public static <T> Optional<T> one(String sql, RowMapper<T> mapper, Object... params) {
        List<T> rows = list(sql, mapper, params);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public static long count(String sql, Object... params) {
        return one(sql, rs -> rs.getLong(1), params).orElse(0L);
    }

    /** Each row as column label -> value, for report queries. */
    public static List<Map<String, Object>> maps(String sql, Object... params) {
        return list(sql, rs -> {
            Map<String, Object> row = new LinkedHashMap<>();
            int n = rs.getMetaData().getColumnCount();
            for (int i = 1; i <= n; i++) {
                row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
            }
            return row;
        }, params);
    }

    public static Map<String, Object> map(String sql, Object... params) {
        List<Map<String, Object>> rows = maps(sql, params);
        return rows.isEmpty() ? new LinkedHashMap<>() : rows.get(0);
    }

    public static int update(String sql, Object... params) {
        try (PreparedStatement ps = prepare(Db.conn(), sql, params)) {
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw DataException.wrap(e);
        }
    }

    /** INSERT returning the generated key. */
    public static long insert(String sql, Object... params) {
        try (PreparedStatement ps = Db.conn().prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, params);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("No generated key returned");
                }
                return keys.getLong(1);
            }
        } catch (SQLException e) {
            throw DataException.wrap(e);
        }
    }

    /** Runs the same statement for many parameter rows in one round trip. */
    public static void batch(String sql, List<Object[]> rows) {
        if (rows.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = Db.conn().prepareStatement(sql)) {
            int n = 0;
            for (Object[] row : rows) {
                bind(ps, row);
                ps.addBatch();
                if (++n % 500 == 0) {
                    ps.executeBatch();
                }
            }
            ps.executeBatch();
        } catch (SQLException e) {
            throw DataException.wrap(e);
        }
    }

    public static void execute(String sql) {
        try (Statement st = Db.conn().createStatement()) {
            st.execute(sql);
        } catch (SQLException e) {
            throw DataException.wrap(e);
        }
    }

    /** Next number from a code sequence, atomically (MySQL has no sequences). */
    public static long nextValue(String sequence) {
        update("UPDATE code_sequences SET next_value = LAST_INSERT_ID(next_value + 1) WHERE name = ?", sequence);
        return one("SELECT LAST_INSERT_ID() - 1", rs -> rs.getLong(1)).orElseThrow();
    }

    /** Reserves a block of numbers from a sequence for batch inserts. */
    public static long reserve(String sequence, int count) {
        update("UPDATE code_sequences SET next_value = LAST_INSERT_ID(next_value + ?) WHERE name = ?", count, sequence);
        return one("SELECT LAST_INSERT_ID() - ?", rs -> rs.getLong(1), count).orElseThrow();
    }

    private static PreparedStatement prepare(Connection c, String sql, Object... params) throws SQLException {
        PreparedStatement ps = c.prepareStatement(sql);
        bind(ps, params);
        return ps;
    }

    private static void bind(PreparedStatement ps, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            Object p = params[i];
            int idx = i + 1;
            if (p == null) {
                ps.setNull(idx, Types.NULL);
            } else if (p instanceof Instant instant) {
                ps.setObject(idx, LocalDateTime.ofInstant(instant, ZoneOffset.UTC));
            } else if (p instanceof Enum<?> e) {
                ps.setString(idx, e.name());
            } else if (p instanceof LocalDate || p instanceof LocalTime || p instanceof LocalDateTime) {
                ps.setObject(idx, p);
            } else {
                ps.setObject(idx, p);
            }
        }
    }

    // ---------------------------------------------------------------- reading columns

    public static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    public static Long longOrNull(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    public static Double doubleOrNull(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }

    public static LocalDate date(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }

    public static LocalTime time(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalTime.class);
    }

    public static <E extends Enum<E>> E enumOf(Class<E> type, ResultSet rs, String column) throws SQLException {
        String v = rs.getString(column);
        return v == null ? null : Enum.valueOf(type, v);
    }

    /** Numeric report values come back as Long, BigDecimal or Double depending on the expression. */
    public static double num(Object v) {
        return v == null ? 0 : ((Number) v).doubleValue();
    }

    public static Double numOrNull(Object v) {
        return v == null ? null : ((Number) v).doubleValue();
    }
}
