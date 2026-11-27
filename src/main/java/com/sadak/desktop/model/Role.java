package com.sadak.desktop.model;

public enum Role {
    DISPATCHER("Dispatcher"),
    DRIVER("Driver"),
    WAREHOUSE("Warehouse");

    private final String label;

    Role(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
