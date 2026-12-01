package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.live.RiskAssessment;
import com.sadak.desktop.live.SimulationEngine;
import com.sadak.desktop.live.TripSummary;
import com.sadak.desktop.model.Incident;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.ui.Icons;
import com.sadak.desktop.ui.IncidentCards;
import com.sadak.desktop.ui.MapData;
import com.sadak.desktop.ui.MapView;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Theme;
import com.sadak.desktop.ui.Ui;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Rectangle;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The control tower: today's figures across the top, the live map, and on the right the trip index
 * (or the selected trip with what's wrong, its incidents, problem simulation and stops).
 */
public class TowerScreen extends Screen {

    private MapView map;
    private final Map<String, Label> kpi = new HashMap<>();
    private final Map<String, VBox> kpiCells = new HashMap<>();
    private final VBox tripRows = new VBox();
    private final VBox incidentRows = new VBox();
    private final VBox fleetRows = new VBox();
    private final StackPane side = new StackPane();
    private final VBox listView = new VBox();
    private final VBox detailView = new VBox();
    private final Label tripCount = Ui.label("", "muted");
    private final Label incidentCount = Ui.label("", "muted");
    private final Label liveStatus = Ui.label("Connecting…", "muted");
    private Long selected;
    private boolean routesLoaded;
    private long lastDetailRefresh;
    /** The light the trip panel shows, so a change of light refreshes the panel at once. */
    private String detailBand;
    private List<TripSummary> summaries = List.of();

    @Override
    public String navKey() {
        return "tower";
    }

    @Override
    public Node build() {
        selected = null;
        routesLoaded = false;
        listView.setVisible(true);
        detailView.setVisible(false);
        detailView.getChildren().clear();
        map = new MapView(false, true);
        map.onSelect(this::select);

        VBox root = new VBox(12, kpiStrip(), main());
        root.getStyleClass().add("tower");
        VBox.setVgrow(root.getChildren().get(1), Priority.ALWAYS);

        Ui.load(() -> Db.read(() -> new Object[] {app.warehouseDao.active(), app.vehicleDao.all()}), data -> {
            @SuppressWarnings("unchecked") var ws = (List<com.sadak.desktop.model.Warehouse>) data[0];
            @SuppressWarnings("unchecked") var vs = (List<Vehicle>) data[1];
            map.call("warehouses", MapData.warehouses(ws));
            map.call("fleet", MapData.vehicles(vs));
            renderFleet(vs);
            refreshTrips();
            refreshPositions();
        });
        refreshKpis();
        refreshIncidents();
        on(Events.PositionsMoved.class, e -> refreshPositions());
        on(Events.TripsEvaluated.class, e -> {
            refreshTrips();
            if (selected != null) {
                TripSummary now = app.monitoring.summary(selected);
                boolean lightChanged = now != null && !now.riskBand().equals(detailBand);
                if (lightChanged || System.currentTimeMillis() - lastDetailRefresh > 8000) {
                    refreshDetail(false);
                }
            }
        });
        on(Events.IncidentChanged.class, e -> {
            refreshIncidents();
            refreshKpis();
            if (selected != null && e.tripId() == selected) {
                refreshDetail(false);
            }
        });
        on(Events.TripChanged.class, e -> routesLoaded = false);
        on(Events.DemoReset.class, e -> shell().open(new TowerScreen()));
        every(15, this::refreshKpis);
        return root;
    }

    // ---------------------------------------------------------------- KPI strip

    private Node kpiStrip() {
        List<Node> cells = new ArrayList<>();
        cells.add(cell("activeTrips", "Trips on the road", noteWith("plannedTrips", " planned to depart")));
        cells.add(cell("deliveredToday", "Delivered today", Ui.legendNote("—")));
        kpi.put("onTimeNote", (Label) ((VBox) cells.get(1)).getChildren().get(2));
        cells.add(cell("atRisk", "Parcels running late or close", Ui.legendNote("projected late or within margin")));
        cells.add(cell("openIncidents", "Open incidents", noteWith("unhandledIncidents", " not picked up")));
        Label idle = Ui.legendFigure("0");
        Label off = Ui.legendFigure("0");
        kpi.put("idleVehicles", idle);
        kpi.put("unavailableVehicles", off);
        HBox vehiclesFig = new HBox(2, idle, Ui.label("/", "legend-figure", "muted"), off);
        vehiclesFig.setAlignment(Pos.BASELINE_LEFT);
        Label inService = Ui.legendNote("0");
        kpi.put("vehiclesInServiceNote", inService);
        cells.add(Ui.legendCell(vehiclesFig, "Vehicles idle / off road", inService));
        Label delay = Ui.legendFigure("0");
        kpi.put("avgDelayMin", delay);
        HBox delayFig = new HBox(2, delay, Ui.label("min", "legend-unit"));
        delayFig.setAlignment(Pos.BASELINE_LEFT);
        cells.add(Ui.legendCell(delayFig, "Average delay today", Ui.legendNote("across late deliveries")));
        for (Node n : cells) {
            ((Region) n).setStyle("-fx-padding: 8 14 10 14;");
        }
        cells.forEach(n -> ((VBox) n).getChildren().stream().filter(c -> c instanceof Label l && l.getStyleClass().contains("legend-figure"))
            .forEach(c -> c.setStyle("-fx-font-size: 34px;")));
        return Ui.legendStrip(cells);
    }

    private VBox cell(String key, String label, Node note) {
        Label fig = Ui.legendFigure("0");
        fig.setStyle("-fx-font-size: 34px;");
        kpi.put(key, fig);
        VBox c = Ui.legendCell(fig, label, note);
        kpiCells.put(key, c);
        return c;
    }

    private Node noteWith(String key, String text) {
        Label n = Ui.label("0", "legend-note");
        kpi.put(key, n);
        HBox h = new HBox(0, n, Ui.legendNote(text));
        return h;
    }

    private void refreshKpis() {
        Ui.load(() -> Db.read(() -> app.reports.kpis(app.clock.now())), k -> {
            long delivered = (long) Sql.num(k.get("delivered"));
            long failed = (long) Sql.num(k.get("failed"));
            long onTime = (long) Sql.num(k.get("onTime"));
            set("activeTrips", k.get("activeTrips"));
            set("plannedTrips", k.get("plannedTrips"));
            set("deliveredToday", delivered);
            kpi.get("onTimeNote").setText(delivered + failed == 0 ? "No deliveries yet" : Math.round(100.0 * onTime / (delivered + failed)) + "% on time");
            int atRisk = app.monitoring.shipmentsAtRisk();
            set("atRisk", atRisk);
            tone("atRisk", atRisk > 0 ? "warn" : null);
            long open = (long) Sql.num(k.get("openIncidents"));
            long unhandled = (long) Sql.num(k.get("unhandledIncidents"));
            set("openIncidents", open);
            set("unhandledIncidents", unhandled);
            tone("openIncidents", unhandled > 0 ? "alert" : open > 0 ? "warn" : null);
            set("idleVehicles", k.get("idleVehicles"));
            set("unavailableVehicles", k.get("unavailableVehicles"));
            kpi.get("vehiclesInServiceNote").setText("of " + (long) Sql.num(k.get("vehiclesInService")) + " in service");
            set("avgDelayMin", Math.round(Sql.num(k.get("avgLate"))));
        });
    }

    private void set(String key, Object value) {
        Label l = kpi.get(key);
        if (l != null) {
            l.setText(value == null ? "—" : String.valueOf(value instanceof Number n ? n.longValue() : value));
        }
    }

    private void tone(String key, String tone) {
        Label l = kpi.get(key);
        l.getStyleClass().removeAll("alert", "warn");
        if (tone != null) {
            l.getStyleClass().add(tone);
        }
    }

    // ---------------------------------------------------------------- map and side panel

    private Node main() {
        StackPane frame = new StackPane(map);
        frame.getStyleClass().add("map-frame");
        VBox.setVgrow(frame, Priority.ALWAYS);
        HBox legend = new HBox(16,
            legendItem(lineSwatch(true), "Planned route"), legendItem(lineSwatch(false), "Travelled"),
            legendItem(square(), "Warehouse"), legendItem(triangle(Theme.FOREST.brighter()), "On track"),
            legendItem(triangle(javafx.scene.paint.Color.web("#e3bd2c")), "Watch"), legendItem(triangle(javafx.scene.paint.Color.web("#d8351b")), "Needs action"),
            Ui.grow(), liveStatus);
        legend.getStyleClass().add("map-legend");
        VBox mapCol = new VBox(0, frame, legend);
        HBox.setHgrow(mapCol, Priority.ALWAYS);

        HBox tabs = new HBox();
        tabs.getStyleClass().add("tabs");
        Button tTrips = sideTab("Trips", tripCount);
        Button tInc = sideTab("Incidents", incidentCount);
        Button tFleet = sideTab("Fleet", null);
        tabs.getChildren().addAll(tTrips, tInc, tFleet);
        ScrollPane tripScroll = scroll(new VBox(tripHeader(), tripRows));
        ScrollPane incScroll = scroll(incidentRows);
        ScrollPane fleetScroll = scroll(fleetRows);
        StackPane panes = new StackPane(tripScroll, incScroll, fleetScroll);
        VBox.setVgrow(panes, Priority.ALWAYS);
        Runnable[] pick = new Runnable[1];
        pick[0] = () -> { };
        tTrips.setOnAction(e -> showPane(tabs, tTrips, panes, tripScroll));
        tInc.setOnAction(e -> showPane(tabs, tInc, panes, incScroll));
        tFleet.setOnAction(e -> showPane(tabs, tFleet, panes, fleetScroll));
        showPane(tabs, tTrips, panes, tripScroll);
        listView.getChildren().setAll(tabs, panes);
        side.getChildren().setAll(listView, detailView);
        detailView.setVisible(false);
        side.getStyleClass().add("tower-side");
        side.setMinWidth(440);
        side.setPrefWidth(470);
        side.setMaxWidth(520);
        HBox main = new HBox(12, mapCol, side);
        return main;
    }

    private Button sideTab(String text, Label count) {
        Button b = new Button(text);
        b.getStyleClass().setAll("tab-btn");
        if (count != null) {
            b.setGraphic(count);
            b.setContentDisplay(javafx.scene.control.ContentDisplay.RIGHT);
        }
        return b;
    }

    private void showPane(HBox tabs, Button tab, StackPane panes, Node pane) {
        tabs.getChildren().forEach(t -> t.getStyleClass().remove("selected"));
        tab.getStyleClass().add("selected");
        panes.getChildren().forEach(p -> p.setVisible(p == pane));
    }

    private ScrollPane scroll(Node content) {
        ScrollPane s = new ScrollPane(content);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return s;
    }

    private Node legendItem(Node swatch, String text) {
        HBox h = new HBox(6, swatch, Ui.label(text));
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private Node lineSwatch(boolean dashed) {
        Line l = new Line(0, 0, 22, 0);
        l.setStrokeWidth(3);
        l.setStroke(dashed ? Theme.BLUE : Theme.INK);
        if (dashed) {
            l.getStrokeDashArray().addAll(5.0, 4.0);
        }
        return l;
    }

    private Node square() {
        Rectangle r = new Rectangle(10, 10);
        r.setFill(Theme.CONTOUR);
        return r;
    }

    private Node triangle(javafx.scene.paint.Color c) {
        Polygon p = new Polygon(6, 0, 12, 12, 0, 12);
        p.setFill(c);
        return p;
    }

    // ---------------------------------------------------------------- live data

    private void refreshPositions() {
        List<Map<String, Object>> frame = MapData.positions(app);
        map.call("positions", frame);
        liveStatus.setText("Live · " + frame.size() + " vehicles · " + Math.round(app.clock.speed()) + "×" + (app.clock.paused() ? " (paused)" : ""));
    }

    private void refreshTrips() {
        summaries = app.monitoring.summaries();
        map.call("trips", MapData.trips(summaries));
        if (!routesLoaded) {
            routesLoaded = true;
            Ui.load(() -> MapData.activeRoutes(app), routes -> map.call("routes", routes));
        }
        renderTrips();
    }

    private Node tripHeader() {
        HBox h = new HBox(6, headCell("STATUS", 100), headCell("TRIP", -1), headCell("VS PLAN", 78), headCell("CONDITION", 92), headCell("SQ.", 30));
        h.getStyleClass().add("trip-head");
        return h;
    }

    private Label headCell(String text, double width) {
        Label l = Ui.label(text);
        if (width > 0) {
            l.setMinWidth(width);
            l.setPrefWidth(width);
            l.setMaxWidth(width);
        } else {
            HBox.setHgrow(l, Priority.ALWAYS);
            l.setMaxWidth(Double.MAX_VALUE);
        }
        return l;
    }

    /** One row of the trip list, kept between monitoring passes so only changed text is redrawn (no blinking). */
    private final class TripRow {
        final HBox row;
        final Label light = Ui.light("LOW", 0);
        final Label why = Ui.wrap("", "cell-sub");
        final Label code = Ui.label("", "code");
        final Label plate = Ui.plate("");
        final Label route = Ui.label("", "cell-sub");
        final Label dev = Ui.label("", "dev");
        final Label stops = Ui.label("", "cell-sub");
        final Label cond = Ui.label("");
        final Region bar = Ui.progress(0);
        final Label grid = Ui.gridRef("");
        String key = "";

        TripRow(long tripId) {
            light.getStyleClass().add("light-sm");
            why.setStyle("-fx-font-size: 11px;");
            plate.getStyleClass().add("plate-sm");
            cond.setStyle("-fx-font-size: 12px;");
            VBox status = new VBox(3, light, why);
            fixed(status, 100);
            HBox codeLine = new HBox(6, code, plate);
            codeLine.setAlignment(Pos.CENTER_LEFT);
            VBox trip = new VBox(2, codeLine, route);
            HBox.setHgrow(trip, Priority.ALWAYS);
            trip.setMinWidth(80);
            VBox vs = new VBox(2, dev, stops);
            vs.setAlignment(Pos.TOP_RIGHT);
            fixed(vs, 78);
            VBox condition = new VBox(4, cond, bar);
            fixed(condition, 92);
            fixed(grid, 30);
            row = new HBox(6, status, trip, vs, condition, grid);
            row.getStyleClass().add("trip-row");
            row.setUserData(tripId);
            row.setOnMouseClicked(e -> select(tripId));
        }

        void update(TripSummary t) {
            String next = String.join("|", t.riskBand(), String.valueOf(t.riskScore()), t.reasons().isEmpty() ? "" : t.reasons().get(0).label(),
                t.code(), t.registration(), t.route(), String.valueOf(t.lateMin()), String.valueOf(t.deviationMin()),
                String.valueOf(t.stopsDone()), String.valueOf(t.stopsTotal()), t.condition(), String.valueOf(t.progress()), t.grid());
            if (next.equals(key)) {
                return;
            }
            key = next;
            Label fresh = Ui.light(t.riskBand(), t.riskScore());
            light.setText(fresh.getText());
            light.setGraphic(fresh.getGraphic());
            light.setTooltip(fresh.getTooltip());
            light.getStyleClass().removeAll("band-LOW", "band-MEDIUM", "band-HIGH");
            light.getStyleClass().add("band-" + (t.riskBand().equals("CRITICAL") ? "HIGH" : t.riskBand()));
            boolean hasWhy = t.reasons() != null && !t.reasons().isEmpty();
            why.setText(hasWhy ? t.reasons().get(0).label() : "");
            why.setVisible(hasWhy);
            why.setManaged(hasWhy);
            code.setText(t.code());
            plate.setText(t.registration().length() > 7 ? t.registration().substring(t.registration().length() - 7) : t.registration());
            route.setText(t.route());
            dev.setText(t.lateMin() != null ? "+" + t.lateMin() + " min late" : Fmt.delta(t.deviationMin()));
            dev.getStyleClass().remove("late");
            if (t.lateMin() != null) {
                dev.getStyleClass().add("late");
            }
            stops.setText(t.stopsDone() + "/" + t.stopsTotal() + " stops");
            cond.setText(t.condition());
            cond.getStyleClass().removeAll("cond-red", "cond-orange", "cond-blue", "cond-ink");
            cond.getStyleClass().add(conditionStyle(t.condition()));
            Region fill = (Region) ((StackPane) bar).getChildren().get(0);
            fill.maxWidthProperty().bind(((StackPane) bar).widthProperty().multiply(Math.max(0, Math.min(100, t.progress())) / 100.0));
            grid.setText(t.grid());
        }
    }

    private final Map<Long, TripRow> rowsById = new HashMap<>();

    private void renderTrips() {
        List<TripSummary> rows = new ArrayList<>(summaries);
        Map<String, Integer> rank = Map.of("HIGH", 2, "CRITICAL", 2, "MEDIUM", 1, "LOW", 0);
        rows.sort((a, b) -> rank.get(b.riskBand()) - rank.get(a.riskBand()) != 0 ? rank.get(b.riskBand()) - rank.get(a.riskBand())
            : b.riskScore() != a.riskScore() ? b.riskScore() - a.riskScore() : a.code().compareTo(b.code()));
        tripCount.setText(String.valueOf(rows.size()));
        if (rows.isEmpty()) {
            rowsById.clear();
            tripRows.getChildren().setAll(Ui.empty("No trips on the road", "Planned trips depart at their start time."));
            return;
        }
        List<Node> ordered = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (TripSummary t : rows) {
            TripRow r = rowsById.computeIfAbsent(t.tripId(), TripRow::new);
            r.update(t);
            r.row.getStyleClass().remove("selected");
            if (selected != null && selected == t.tripId()) {
                r.row.getStyleClass().add("selected");
            }
            ordered.add(r.row);
            seen.add(t.tripId());
        }
        rowsById.keySet().removeIf(id -> !seen.contains(id));
        // Only touch the list when the order or the set of trips changed.
        if (!tripRows.getChildren().equals(ordered)) {
            tripRows.getChildren().setAll(ordered);
        }
    }

    private static void fixed(Region r, double w) {
        r.setMinWidth(w);
        r.setPrefWidth(w);
        r.setMaxWidth(w);
    }

    static String conditionStyle(String condition) {
        return switch (condition) {
            case "Breakdown", "Off route", "GPS lost", "Stuck" -> "cond-red";
            case "Running late" -> "cond-orange";
            case "At stop" -> "cond-blue";
            default -> "cond-ink";
        };
    }

    private void refreshIncidents() {
        Ui.load(() -> Db.read(() -> app.incidentDao.openBySeverity()), list -> {
            incidentCount.setText(list.isEmpty() ? "" : String.valueOf(list.size()));
            incidentRows.getChildren().clear();
            if (list.isEmpty()) {
                incidentRows.getChildren().add(Ui.empty("No open incidents", "Monitoring checks every live trip every few seconds."));
                return;
            }
            for (Incident i : list) {
                VBox text = new VBox(2, Ui.wrap(i.type.label() + " · " + i.title, "strong"),
                    Ui.wrap((i.tripCode == null ? "" : i.tripCode) + " · main fix: " + i.type.fix() + (i.ownerUsername != null ? " · " + i.ownerUsername : ""), "cell-sub"));
                ((Label) text.getChildren().get(0)).setStyle("-fx-font-size: 13px;");
                VBox sev = new VBox(Ui.incidentStatus(i.status));
                fixed(sev, 84);
                HBox row = new HBox(10, sev, text);
                HBox.setHgrow(text, Priority.ALWAYS);
                row.getStyleClass().add("note-item");
                row.setOnMouseClicked(e -> go(new IncidentScreen(i.id)));
                incidentRows.getChildren().add(row);
            }
        });
    }

    private void renderFleet(List<Vehicle> vehicles) {
        fleetRows.getChildren().clear();
        for (Vehicle v : vehicles) {
            VBox who = new VBox(2, Ui.plate(v.registration), Ui.label(v.type + " · " + v.capacityKg + " kg", "cell-sub"));
            HBox.setHgrow(who, Priority.ALWAYS);
            Label status = Ui.label(v.status.label());
            fixed(status, 100);
            Label base = Ui.label(v.homeWarehouseName);
            fixed(base, 110);
            HBox row = new HBox(8, who, status, base);
            row.getStyleClass().add("trip-row");
            row.setOnMouseClicked(e -> go(new VehicleScreen(v.id)));
            fleetRows.getChildren().add(row);
        }
    }

    // ---------------------------------------------------------------- selected trip

    private void select(long tripId) {
        selected = tripId;
        listView.setVisible(false);
        detailView.setVisible(true);
        detailView.getChildren().setAll(Ui.empty(null, "Loading trip…"));
        map.call("select", tripId);
        renderTrips();
        refreshDetail(true);
    }

    private void deselect() {
        selected = null;
        detailView.setVisible(false);
        listView.setVisible(true);
        map.call("select", null);
        renderTrips();
    }

    private record Detail(Trip trip, List<Incident> incidents, Map<Long, Integer> parcels, Map<Long, Instant> deadlines,
                          Map<String, Object> mapDetail) {
    }

    private void refreshDetail(boolean fit) {
        if (selected == null) {
            return;
        }
        long id = selected;
        lastDetailRefresh = System.currentTimeMillis();
        Ui.load(() -> Db.read(() -> {
            Trip trip = app.tripDao.get(id);
            List<Incident> open = app.incidentDao.openForTrip(id);
            Map<Long, Integer> parcels = new HashMap<>();
            Map<Long, Instant> deadlines = new HashMap<>();
            for (Shipment s : app.shipmentDao.byTrip(id)) {
                if (s.stopId != null) {
                    parcels.merge(s.stopId, 1, Integer::sum);
                    deadlines.merge(s.stopId, s.deadline, (a, b) -> a.isBefore(b) ? a : b);
                }
            }
            return new Detail(trip, open, parcels, deadlines, MapData.tripDetail(app, trip, fit, false, false));
        }), d -> {
            if (selected == null || selected != id) {
                return;
            }
            map.call("detail", d.mapDetail());
            renderDetail(d);
        });
    }

    private void renderDetail(Detail d) {
        Trip trip = d.trip();
        TripSummary t = app.monitoring.summary(trip.id);
        detailBand = t != null ? t.riskBand() : null;
        boolean live = trip.status == TripStatus.IN_PROGRESS;

        Label title = Ui.label(trip.code, "detail-title");
        HBox titleLine = new HBox(8, title, Ui.plate(trip.vehicle.registration));
        titleLine.setAlignment(Pos.CENTER_LEFT);
        Label sub = Ui.label(trip.warehouse.name + " · " + trip.driver.fullName + " · " + trip.driver.phone, "muted");
        sub.setStyle("-fx-font-size: 13px;");
        VBox headLeft = new VBox(4, titleLine, sub);
        HBox.setHgrow(headLeft, Priority.ALWAYS);
        Node headRight = t != null ? Ui.light(t.riskBand(), t.riskScore()) : Ui.small(trip.status.label());
        HBox head = new HBox(12, headLeft, headRight);
        head.getStyleClass().add("detail-head");

        Node facts;
        if (t != null) {
            GridPane g = new GridPane();
            for (int i = 0; i < 3; i++) {
                ColumnConstraints cc = new ColumnConstraints();
                cc.setPercentWidth(33.33);
                g.getColumnConstraints().add(cc);
            }
            HBox stops = new HBox(0, Ui.label(String.valueOf(t.stopsDone()), "detail-figure", "figure"),
                Ui.label("/" + t.stopsTotal(), "figure", "muted"));
            stops.setAlignment(Pos.BASELINE_LEFT);
            g.add(fact(stops, "stops done"), 0, 0);
            g.add(fact(Ui.label(Fmt.time(t.nextEta()), "detail-figure", "figure"), "next: " + (t.nextStop() == null ? "—" : t.nextStop())), 1, 0);
            Label dev = Ui.label(t.lateMin() != null ? "+" + t.lateMin() : Fmt.delta(t.deviationMin()).replace(" min", ""), "detail-figure", "figure");
            if (t.lateMin() != null) {
                dev.getStyleClass().add("band-HIGH");
            }
            g.add(fact(dev, (t.lateMin() != null ? "min past deadline" : "min vs plan") + " · pace ×" + t.pace()), 2, 0);
            g.setStyle("-fx-border-color: transparent transparent -rule-soft transparent;");
            facts = g;
        } else {
            Label l = Ui.small(trip.status == TripStatus.PLANNED ? "Planned to depart at " + Fmt.time(trip.plannedStart) : "This trip is no longer on the road.");
            l.setStyle("-fx-padding: 10 14 10 14;");
            facts = l;
        }

        VBox wrong = new VBox(4, Ui.caps("What's wrong"), whatsWrong(t));
        for (Incident i : d.incidents()) {
            wrong.getChildren().add(IncidentCards.tripCard(app, i, trip.driver.phone, () -> refreshDetail(false)));
        }
        if (t != null) {
            Label pts = Ui.small("Risk points " + t.riskScore() + " · checked every few seconds");
            pts.setStyle("-fx-padding: 6 0 0 0;");
            wrong.getChildren().add(pts);
        }
        wrong.getStyleClass().add("detail-section");

        VBox body = new VBox(facts, wrong);
        if (live && trip.vehicle.simulated) {
            body.getChildren().add(simulate(trip.id));
        }
        body.getChildren().add(stops(trip, d));

        ScrollPane scroll = scroll(body);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        HBox foot = new HBox(8, Ui.btn("All trips", "arrow-left", this::deselect, "btn-quiet"), Ui.grow(),
            Ui.btn("Open trip", "arrow-up-right", () -> go(new TripScreen(trip.id)), "btn-primary"));
        foot.getStyleClass().add("panel-foot");
        detailView.getChildren().setAll(head, scroll, foot);
    }

    private VBox fact(Node figure, String label) {
        VBox v = new VBox(2, figure, Ui.wrap(label, "detail-label"));
        v.getStyleClass().add("detail-fact");
        return v;
    }

    /** Red problems need action, yellow ones are heads-ups. */
    private Node whatsWrong(TripSummary t) {
        if (t == null || t.reasons() == null || t.reasons().isEmpty()) {
            return Ui.small("Nothing. On its road, on time, GPS reporting.");
        }
        VBox list = new VBox();
        for (RiskAssessment.Contribution r : t.reasons()) {
            Label pts = Ui.label("+" + r.points(), "reason-pts", r.watch() ? "band-MEDIUM" : "band-HIGH");
            VBox what = new VBox(1, Ui.label(r.label(), "reason-what"), Ui.wrap(r.detail(), "reason-why"));
            HBox.setHgrow(what, Priority.ALWAYS);
            HBox row = new HBox(8, pts, what);
            row.getStyleClass().add("reason-row");
            list.getChildren().add(row);
        }
        return list;
    }

    private Node simulate(long tripId) {
        SimulationEngine.Scenario scen = app.simulation.scenarioOf(tripId);
        GridPane g = new GridPane();
        g.setHgap(6);
        g.setVgap(6);
        for (int i = 0; i < 3; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(33.33);
            g.getColumnConstraints().add(cc);
        }
        Button slow = simBtn("Slow down", "snail", scen == SimulationEngine.Scenario.SLOW, () -> scenario(tripId, "SLOW"));
        Button stuck = simBtn("Stuck 20 min", "timer", false, () -> scenario(tripId, "EXTEND_STOP"));
        Button detour = simBtn("Detour", "signpost", scen == SimulationEngine.Scenario.DETOUR, () -> scenario(tripId, "DETOUR"));
        Button gps = simBtn("GPS lost", "wifi-off", scen == SimulationEngine.Scenario.SILENT, () -> scenario(tripId, "SILENT"));
        Button breakdown = simBtn("Breakdown", "wrench", scen == SimulationEngine.Scenario.BREAKDOWN, () -> scenario(tripId, "BREAKDOWN"));
        breakdown.getStyleClass().add("btn-danger");
        Button normal = simBtn("Back to normal", "refresh-cw", false, () -> scenario(tripId, "NORMAL"));
        normal.getStyleClass().add("btn-quiet");
        g.addRow(0, slow, stuck, detour);
        g.addRow(1, gps, breakdown, normal);
        VBox sec = new VBox(8, Ui.caps("Simulate a problem"), g);
        int extra = app.simulation.extraDwellOf(tripId);
        if (extra > 0) {
            sec.getChildren().add(Ui.small("Next stop will take " + extra + " min longer."));
        }
        sec.getStyleClass().add("detail-section");
        return sec;
    }

    private Button simBtn(String text, String icon, boolean pressed, Runnable action) {
        Button b = Ui.btn(text, icon, action, "btn-sm");
        b.setMaxWidth(Double.MAX_VALUE);
        if (pressed) {
            b.getStyleClass().add("pressed-on");
            b.setGraphic(Icons.of(icon, 15, Theme.PAPER));
        }
        return b;
    }

    private void scenario(long tripId, String scenario) {
        if (scenario.equals("BREAKDOWN")) {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Pretend the driver reported a breakdown? This opens a Breakdown incident.",
                ButtonType.OK, ButtonType.CANCEL);
            a.setHeaderText("Simulate a breakdown");
            if (a.showAndWait().filter(b -> b == ButtonType.OK).isEmpty()) {
                return;
            }
        }
        Map<String, String> labels = Map.of("SLOW", "Vehicle slowed to 45% of planned speed",
            "EXTEND_STOP", "Truck will be stuck 20 min at its next stop",
            "DETOUR", "Vehicle will leave its route for the next few kilometres",
            "SILENT", "Truck stopped sending its position", "BREAKDOWN", "Breakdown reported", "NORMAL", "Vehicle back to normal");
        Ui.act(() -> {
            if (scenario.equals("EXTEND_STOP")) {
                app.simulation.extendStop(tripId, 20);
            } else {
                app.simulation.apply(tripId, SimulationEngine.Scenario.valueOf(scenario));
            }
        }, labels.get(scenario), () -> refreshDetail(false));
    }

    private Node stops(Trip trip, Detail d) {
        VBox list = new VBox(0);
        int nextIdx = -1;
        for (int i = 0; i < trip.stops.size(); i++) {
            StopStatus st = trip.stops.get(i).status;
            if (st == StopStatus.PENDING || st == StopStatus.ARRIVED) {
                nextIdx = i;
                break;
            }
        }
        for (int i = 0; i < trip.stops.size(); i++) {
            TripStop s = trip.stops.get(i);
            Instant due = d.deadlines().get(s.id);
            boolean late = s.status != StopStatus.COMPLETED && s.eta != null && due != null && s.eta.isAfter(due);
            HBox times = new HBox(10);
            if (s.status == StopStatus.COMPLETED || s.status == StopStatus.FAILED) {
                times.getChildren().addAll(meta("arrived ", Fmt.time(s.actualArrival), false), Ui.label("planned " + Fmt.time(s.plannedArrival), "t-meta"));
            } else {
                times.getChildren().addAll(meta("ETA ", Fmt.time(s.eta), late), Ui.label("planned " + Fmt.time(s.plannedArrival), "t-meta"));
                if (due != null) {
                    times.getChildren().add(Ui.label("due " + Fmt.time(due), late ? "late" : "t-meta"));
                }
            }
            int n = d.parcels().getOrDefault(s.id, 0);
            times.getChildren().add(Ui.label(n + (n == 1 ? " parcel" : " parcels"), "t-meta"));
            if (s.status == StopStatus.FAILED) {
                times.getChildren().add(Ui.label("failed", "late"));
            }
            if (s.kind == TripStop.Kind.TRANSFER) {
                times.getChildren().add(Ui.label("cargo transfer", "t-meta"));
            }
            HBox headLine = new HBox(8, Ui.wrap(s.seq + ". " + s.name, "t-head"), Ui.grow(), Ui.gridRef(com.sadak.desktop.core.GridReference.of(s.lat, s.lng)));
            VBox text = new VBox(2, headLine, times);
            HBox.setHgrow(text, Priority.ALWAYS);
            list.getChildren().add(timelineItem(text, s.status, i == nextIdx, i == trip.stops.size() - 1, s.kind == TripStop.Kind.TRANSFER));
        }
        VBox sec = new VBox(8, Ui.caps("Stops"), list);
        sec.getStyleClass().add("detail-section");
        return sec;
    }

    private HBox meta(String prefix, String value, boolean late) {
        HBox h = new HBox(0, Ui.label(prefix, "t-meta"), Ui.label(value, late ? "late" : "t-meta-b"));
        return h;
    }

    /** A timeline node: a circle on a vertical rule, filled for done, red for failed, blue ring for next. */
    public static HBox timelineItem(Node content, StopStatus status, boolean next, boolean last, boolean transfer) {
        Circle node = new Circle(7.5);
        node.setStrokeWidth(2);
        node.setStroke(Theme.INK);
        node.setFill(Theme.PAPER);
        switch (status) {
            case COMPLETED -> node.setFill(Theme.INK);
            case FAILED -> {
                node.setFill(Theme.ROAD);
                node.setStroke(Theme.ROAD);
            }
            case SKIPPED -> node.getStrokeDashArray().addAll(3.0, 2.0);
            case ARRIVED -> {
                node.setStroke(Theme.BLUE);
                node.setFill(javafx.scene.paint.Color.web("#dce8f2"));
            }
            default -> {
            }
        }
        if (next) {
            node.setStroke(Theme.BLUE);
            node.setEffect(new javafx.scene.effect.DropShadow(0, 0, 0, javafx.scene.paint.Color.web("#dce8f2")) {{
                setSpread(1);
                setRadius(4);
            }});
        }
        Region rule = new Region();
        rule.setStyle("-fx-background-color: -rule-soft;");
        rule.setMinWidth(1);
        rule.setMaxWidth(1);
        VBox.setVgrow(rule, Priority.ALWAYS);
        rule.setVisible(!last);
        VBox gutter = new VBox(0, node, rule);
        gutter.setAlignment(Pos.TOP_CENTER);
        gutter.setMinWidth(18);
        gutter.setStyle("-fx-padding: 3 0 0 0;");
        HBox item = new HBox(10, gutter, content);
        item.setStyle("-fx-padding: 0 0 14 0;");
        return item;
    }
}
