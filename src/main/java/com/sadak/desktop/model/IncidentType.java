package com.sadak.desktop.model;

/** Each kind of problem has one recommended fix. */
public enum IncidentType {
    SLA_RISK("Will be late", "Give customer a new time", true),
    BREAKDOWN("Breakdown", "Send replacement truck", false),
    LONG_STOP("Truck stuck", "Call the driver", true),
    ROUTE_DEVIATION("Off route", "Call the driver", true),
    LOCATION_STALE("GPS lost", "Call the driver", true),
    NOT_DEPARTED("Hasn't left yet", "Call the driver", true);

    private final String label;
    private final String fix;
    private final boolean autoClears;

    IncidentType(String label, String fix, boolean autoClears) {
        this.label = label;
        this.fix = fix;
        this.autoClears = autoClears;
    }

    public String label() {
        return label;
    }

    public String fix() {
        return fix;
    }

    public boolean callsDriver() {
        return fix.equals("Call the driver");
    }

    /** Whether the incident can close itself when the condition goes away. */
    public boolean autoClears() {
        return autoClears;
    }
}
