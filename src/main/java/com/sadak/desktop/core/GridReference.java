package com.sadak.desktop.core;

/**
 * The map sheet's grid: lettered columns and numbered rows of 0.25 degree squares over Punjab,
 * so people can say "the truck is in G6" on a call. Same grid as the web edition.
 */
public final class GridReference {

    public static final double WEST = 73.75;
    public static final double NORTH = 32.55;
    public static final double CELL = 0.25;
    public static final int COLUMNS = 13;
    public static final int ROWS = 12;

    private GridReference() {
    }

    public static String of(double lat, double lng) {
        int col = (int) Math.floor((lng - WEST) / CELL);
        int row = (int) Math.floor((NORTH - lat) / CELL);
        if (col < 0 || col >= COLUMNS || row < 0 || row >= ROWS) {
            return "—";
        }
        return String.valueOf((char) ('A' + col)) + (row + 1);
    }

    public static String of(GeoPoint p) {
        return p == null ? "—" : of(p.lat(), p.lng());
    }
}
