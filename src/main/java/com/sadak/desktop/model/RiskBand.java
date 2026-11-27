package com.sadak.desktop.model;

/** A trip's light. */
public enum RiskBand {
    LOW("On track"),
    MEDIUM("Watch"),
    HIGH("Needs action");

    private final String label;

    RiskBand(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean atLeast(RiskBand other) {
        return ordinal() >= other.ordinal();
    }
}
