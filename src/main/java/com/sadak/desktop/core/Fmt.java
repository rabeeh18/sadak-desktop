package com.sadak.desktop.core;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Formatting used across the screens, so times, distances and weights read the same everywhere. */
public final class Fmt {

    public static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter CLOCK_DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);

    private static SimClock clock;

    private Fmt() {
    }

    public static void use(SimClock c) {
        clock = c;
    }

    public static Instant now() {
        return clock == null ? Instant.now() : clock.now();
    }

    public static LocalDate today() {
        return LocalDate.ofInstant(now(), ZONE);
    }

    public static String time(Instant i) {
        return i == null ? "—" : TIME.format(i.atZone(ZONE));
    }

    /** Time only for today, day and time otherwise. */
    public static String when(Instant i) {
        if (i == null) {
            return "—";
        }
        return i.atZone(ZONE).toLocalDate().equals(today()) ? time(i) : DAY_TIME.format(i.atZone(ZONE));
    }

    public static String dateTime(Instant i) {
        return i == null ? "—" : DAY_TIME.format(i.atZone(ZONE));
    }

    public static String day(Instant i) {
        return i == null ? "—" : DAY.format(i.atZone(ZONE));
    }

    public static String day(LocalDate d) {
        return d == null ? "—" : DAY.format(d);
    }

    public static String shortDay(LocalDate d) {
        return d == null ? "—" : SHORT_DAY.format(d);
    }

    public static String clockDate(Instant i) {
        return CLOCK_DATE.format(i.atZone(ZONE));
    }

    public static String ago(Instant i) {
        if (i == null) {
            return "—";
        }
        long s = Duration.between(i, now()).toSeconds();
        if (s < 60) {
            return "just now";
        }
        if (s < 3600) {
            return (s / 60) + " min ago";
        }
        if (s < 86_400) {
            return (s / 3600) + " h ago";
        }
        return dateTime(i);
    }

    public static String duration(Duration d) {
        if (d == null) {
            return "—";
        }
        long m = d.toMinutes();
        return m < 60 ? m + " min" : (m / 60) + " h " + String.format("%02d", m % 60) + " min";
    }

    public static String between(Instant a, Instant b) {
        return a == null || b == null ? "—" : duration(Duration.between(a, b));
    }

    /** "+4 min", "−2 min" or "on plan". */
    public static String delta(Integer minutes) {
        if (minutes == null) {
            return "—";
        }
        if (minutes == 0) {
            return "on plan";
        }
        return (minutes > 0 ? "+" : "−") + Math.abs(minutes) + " min";
    }

    public static String km(Number meters) {
        return meters == null ? "—" : String.format(Locale.ENGLISH, "%.1f km", meters.doubleValue() / 1000);
    }

    public static String pct(Double v) {
        return v == null ? "—" : String.format(Locale.ENGLISH, "%.1f%%", v);
    }

    public static String one(double v) {
        return String.format(Locale.ENGLISH, "%.1f", v);
    }

    /** A ratio of actual to planned as "+12.3%". */
    public static String ratioDelta(Double ratio) {
        if (ratio == null) {
            return "—";
        }
        double pct = (ratio - 1) * 100;
        return (pct >= 0 ? "+" : "−") + String.format(Locale.ENGLISH, "%.1f%%", Math.abs(pct));
    }

    public static String humanize(String constant) {
        if (constant == null || constant.isBlank()) {
            return "—";
        }
        String s = constant.replace('_', ' ').toLowerCase(Locale.ENGLISH);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    public static String plural(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }
}
