package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.live.RiskAssessment;
import com.sadak.desktop.live.TripSummary;
import com.sadak.desktop.model.Incident;
import com.sadak.desktop.model.RouteVersion;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.service.RecommendationService;
import com.sadak.desktop.ui.Dialogs;
import com.sadak.desktop.ui.MapData;
import com.sadak.desktop.ui.MapView;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One trip: figures, the route map, stops (recordable while live), incidents, reassignment and history. */
public class TripScreen extends Screen {

    private final long tripId;
    private final StackPane holder = new StackPane();
    private MapView map;

    public TripScreen(long tripId) {
        this.tripId = tripId;
    }

    @Override
    public String navKey() {
        return "trips";
    }

    private record Data(Trip trip, List<Shipment> shipments, Map<Long, TripDao.Proof> proofs, List<Incident> incidents,
                        List<RouteVersion> routes, List<TripDao.Assignment> assignments, List<LogDao.RiskEval> risk,
                        RecommendationService.Recommendation rec, Map<String, Object> mapDetail) {
    }

    @Override
    public Node build() {
        map = new MapView(true, true);
        map.setPrefHeight(420);
        map.setMinHeight(420);
        holder.getChildren().setAll(Ui.empty(null, "Loading trip…"));
        load();
        onEach(Events.TripChanged.class, e -> e.tripId() == tripId, e -> load());
        return holder;
    }

    private void load() {
        Ui.load(() -> Db.read(() -> {
            Trip trip = app.tripDao.get(tripId);
            RecommendationService.Recommendation rec = trip.status.isLive() ? app.recommendations.forTrip(tripId) : null;
            return new Data(trip, app.shipmentDao.byTrip(tripId), app.tripDao.proofs(tripId), app.incidentDao.forTrip(tripId),
                app.tripDao.routes(tripId), app.tripDao.assignments(tripId), app.logDao.riskHistory(tripId, 12), rec,
                MapData.tripDetail(app, trip, true, true, true));
        }), this::render);
    }

    private void render(Data d) {
        Trip trip = d.trip();
        TripSummary live = app.monitoring.summary(trip.id);
        map.call("detail", d.mapDetail());

        HBox title = new HBox(10, Ui.label(trip.code, "page-title"), Ui.tripStatus(trip.status));
        title.setAlignment(Pos.CENTER_LEFT);
        if (live != null) {
            title.getChildren().add(Ui.light(live.riskBand(), live.riskScore()));
        } else if (trip.riskScore > 0 && trip.status != TripStatus.CANCELLED) {
            title.getChildren().add(Ui.light(trip.riskBand, trip.riskScore));
        }
        HBox sub = new HBox(6, Ui.muted(trip.warehouse.name + " ·"), Ui.plate(trip.vehicle.registration),
            Ui.muted(trip.vehicle.type + " · " + trip.driver.fullName + " (" + trip.driver.phone + ")"));
        sub.setAlignment(Pos.CENTER_LEFT);
        HBox actions = new HBox(8);
        actions.setAlignment(Pos.BOTTOM_RIGHT);
        if (trip.status == TripStatus.PLANNED) {
            actions.getChildren().add(Ui.btn("Start trip", "play", () -> Ui.act(() -> app.trips.start(tripId), "Trip started.", this::load), "btn-primary"));
        }
        if (trip.status == TripStatus.IN_PROGRESS) {
            actions.getChildren().add(Ui.btn("Recalculate route", "route", () -> Ui.act(() -> app.trips.recalculateRoute(tripId, null),
                "Route recalculated from the vehicle's position.", this::load)));
        }
        if (trip.status.isLive()) {
            actions.getChildren().add(Ui.btn("Control tower", "map", () -> shell().open(new TowerScreen())));
            actions.getChildren().add(Ui.btn("Cancel trip", null, () -> {
                if (Dialogs.confirm("Cancel " + trip.code, "Cancel this trip? Undelivered shipments go back to planning.")) {
                    Ui.act(() -> app.trips.cancel(tripId, "Cancelled by dispatcher"), "Trip cancelled.", this::load);
                }
            }, "btn-danger"));
        }
        Label back = Ui.label("← All trips", "back-link");
        back.setOnMouseClicked(e -> back());
        VBox headLeft = new VBox(4, back, title, sub);
        HBox head = new HBox(16, headLeft, Ui.grow(), actions);
        head.setAlignment(Pos.BOTTOM_LEFT);

        long done = trip.completedStopCount();
        List<Node> cells = new ArrayList<>();
        cells.add(Ui.legendCell(Ui.legendFigure(done + "/" + trip.stops.size()), "Stops done",
            Ui.legendNote(d.shipments().size() + " shipments · " + trip.totalWeightKg + " kg")));
        cells.add(Ui.legendCell(Ui.legendFigure(Fmt.time(trip.plannedStart)), "Planned start", Ui.legendNote(Fmt.day(trip.plannedStart))));
        cells.add(Ui.legendCell(Ui.legendFigure(Fmt.time(trip.actualStart)), "Departed",
            Ui.legendNote(trip.actualStart == null ? "not yet" : departedNote((int) Duration.between(trip.plannedStart, trip.actualStart).toMinutes()))));
        String endFig = trip.actualEnd != null ? Fmt.time(trip.actualEnd) : live != null ? Fmt.time(live.nextEta()) : Fmt.time(trip.plannedEnd);
        String endLabel = trip.actualEnd != null ? "Finished" : live != null ? "Next stop ETA" : "Planned finish";
        String endNote = trip.actualEnd != null ? Fmt.between(trip.actualStart, trip.actualEnd) + " on the road" : live != null ? live.nextStop() : Fmt.day(trip.plannedEnd);
        cells.add(Ui.legendCell(Ui.legendFigure(endFig), endLabel, Ui.legendNote(endNote)));
        cells.add(Ui.legendCell(Ui.legendFigure(trip.delayAdjustMin == 0 ? "0" : Fmt.delta(trip.delayAdjustMin)), "Manual ETA adjustment",
            Ui.legendNote("added to every remaining ETA")));

        VBox left = new VBox(16, routePanel(), stopsPanel(d));
        if (!d.incidents().isEmpty()) {
            left.getChildren().add(incidentsPanel(d.incidents()));
        }
        VBox right = new VBox(16, wrongPanel(trip, live));
        if (trip.status.isLive() && d.rec() != null) {
            right.getChildren().addAll(reassignPanel(trip, d.rec()), adjustPanel(trip));
        }
        right.getChildren().addAll(routesPanel(d.routes()), assignmentsPanel(d.assignments()));
        if (!d.risk().isEmpty()) {
            right.getChildren().add(historyPanel(d.risk()));
        }
        right.setMinWidth(380);
        right.setPrefWidth(380);
        right.setMaxWidth(380);
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox grid = new HBox(16, left, right);
        holder.getChildren().setAll(Ui.page(head, Ui.legendStrip(cells), grid));
    }

    private static String departedNote(int minutes) {
        return minutes == 0 ? "on time" : Fmt.delta(minutes) + " vs plan";
    }

    private Node routePanel() {
        HBox key = new HBox(6, Ui.label("- - -", "text-blue"), Ui.small("planned"), Ui.label("—", "strong"), Ui.small("travelled"));
        key.setAlignment(Pos.CENTER_RIGHT);
        return Ui.panel("Route", key, map);
    }

    private Node stopsPanel(Data d) {
        Trip trip = d.trip();
        Map<Long, List<Shipment>> byStop = new HashMap<>();
        d.shipments().forEach(s -> {
            if (s.stopId != null) {
                byStop.computeIfAbsent(s.stopId, k -> new ArrayList<>()).add(s);
            }
        });
        TableView<TripStop> t = Ui.table(null);
        t.getColumns().addAll(List.of(
            Ui.col("#", 36, s -> String.valueOf(s.seq)),
            Ui.nodeCol("Stop", 260, s -> {
                VBox v = new VBox(1, Ui.label(s.name, "strong"), Ui.label(s.address, "cell-sub"));
                TripDao.Proof p = d.proofs().get(s.id);
                if (p != null) {
                    v.getChildren().add(Ui.label("Received by " + p.recipient() + " at " + Fmt.time(p.at()) + (p.note() != null ? " · " + p.note() : ""), "cell-sub"));
                }
                return v;
            }),
            Ui.nodeCol("Sq.", 44, s -> Ui.gridRef(GridReference.of(s.lat, s.lng))),
            Ui.col("Planned", 70, s -> Fmt.time(s.plannedArrival)),
            Ui.col("ETA / actual", 90, s -> s.actualArrival != null ? Fmt.time(s.actualArrival) : Fmt.time(s.eta)),
            Ui.col("Due", 60, s -> {
                List<Shipment> l = byStop.get(s.id);
                return l == null || l.isEmpty() ? "—" : Fmt.time(l.get(0).deadline);
            }),
            Ui.nodeCol("Shipments", 130, s -> {
                VBox v = new VBox(1);
                for (Shipment sh : byStop.getOrDefault(s.id, List.of())) {
                    v.getChildren().add(Ui.link(sh.trackingNo, () -> go(new ShipmentScreen(sh.id))));
                    if (sh.customerNote != null) {
                        Label n = Ui.wrap("Customer: " + sh.customerNote, "cell-sub");
                        n.setStyle("-fx-text-fill: -ochre;");
                        v.getChildren().add(n);
                    }
                }
                if (s.kind == TripStop.Kind.TRANSFER) {
                    v.getChildren().add(Ui.muted("cargo transfer"));
                }
                return v;
            }),
            Ui.nodeCol("Status", 100, s -> Ui.stopStatus(s.status)),
            Ui.nodeCol("", 90, s -> trip.status == TripStatus.IN_PROGRESS && !s.status.isDone() && s.kind == TripStop.Kind.DELIVERY
                ? Ui.btn("Record", null, () -> record(trip, s), "btn-sm", "btn-quiet") : Ui.label(""))));
        t.setItems(FXCollections.observableArrayList(trip.stops));
        t.setFixedCellSize(-1);
        t.setPrefHeight(Math.min(560, 40 + trip.stops.size() * 64));
        return Ui.panel("Stops", null, t);
    }

    /** "Record" on a stop: delivered (who received it) or failed (why). */
    private void record(Trip trip, TripStop s) {
        TextField recipient = new TextField();
        recipient.setPromptText("Name of the person who signed");
        ComboBox<String> reason = new ComboBox<>(FXCollections.observableArrayList("Recipient not available", "Shop closed",
            "Address not found", "Refused by recipient", "Access road blocked"));
        reason.setValue("Recipient not available");
        javafx.scene.control.ToggleGroup g = new javafx.scene.control.ToggleGroup();
        javafx.scene.control.RadioButton delivered = new javafx.scene.control.RadioButton("Delivered");
        javafx.scene.control.RadioButton failed = new javafx.scene.control.RadioButton("Failed");
        delivered.setToggleGroup(g);
        failed.setToggleGroup(g);
        delivered.setSelected(true);
        if (Dialogs.form("Stop " + s.seq + " · " + s.name, "Record", new HBox(16, delivered, failed),
                Ui.field("Received by", recipient, null), Ui.field("Failure reason", reason, "Used only when the delivery failed"))) {
            if (delivered.isSelected()) {
                Ui.act(() -> app.trips.completeStop(trip.id, s.id, recipient.getText(), null, null), "Delivery recorded.", this::load);
            } else {
                Ui.act(() -> app.trips.failStop(trip.id, s.id, reason.getValue()), "Delivery marked as failed.", this::load);
            }
        }
    }

    private Node incidentsPanel(List<Incident> incidents) {
        TableView<Incident> t = Ui.table(i -> go(new IncidentScreen(i.id)));
        t.getColumns().addAll(List.of(
            Ui.nodeCol("Incident", 280, i -> Ui.two(i.type.label(), i.title, "link")),
            Ui.nodeCol("Status", 110, i -> Ui.incidentStatus(i.status)),
            Ui.col("Detected", 100, i -> Fmt.when(i.detectedAt)),
            Ui.col("Outcome", 240, i -> i.resolution == null ? "—" : i.resolution)));
        t.setItems(FXCollections.observableArrayList(incidents));
        Ui.fitRows(t, 8);
        return Ui.panel("Incidents", null, t);
    }

    private Node wrongPanel(Trip trip, TripSummary live) {
        VBox body = Ui.body();
        if (live != null && !live.reasons().isEmpty()) {
            for (RiskAssessment.Contribution r : live.reasons()) {
                body.getChildren().add(reason("+" + r.points(), r.watch() ? "band-MEDIUM" : "band-HIGH", r.label(), r.detail()));
            }
        } else if (live == null && trip.riskReasons != null && trip.riskScore > 0) {
            for (String line : trip.riskReasons.lines().filter(l -> !l.isBlank()).toList()) {
                int space = line.indexOf(' ');
                body.getChildren().add(reason(space > 0 ? line.substring(0, space) : "", "band-" + trip.riskBand.name(), null,
                    space > 0 ? line.substring(space + 1) : line));
            }
        } else {
            body.getChildren().add(Ui.small("Nothing wrong."));
        }
        body.getChildren().add(Ui.wrap("Red problems need action and open an incident; yellow ones are heads-ups. The points show how much each one adds.", "small", "muted"));
        return Ui.panel("What's wrong", live != null ? Ui.small("live") : null, body);
    }

    static Node reason(String pts, String band, String what, String why) {
        VBox text = new VBox(1);
        if (what != null) {
            text.getChildren().add(Ui.label(what, "reason-what"));
        }
        text.getChildren().add(Ui.wrap(why, "reason-why"));
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox row = new HBox(8, Ui.label(pts, "reason-pts", band), text);
        row.getStyleClass().add("reason-row");
        return row;
    }

    private Node reassignPanel(Trip trip, RecommendationService.Recommendation rec) {
        VBox body = Ui.body();
        if (rec.candidates().isEmpty()) {
            body.getChildren().add(Ui.wrap("No available vehicle with a free driver can take this load right now.", "small", "muted"));
        }
        rec.candidates().stream().limit(3).forEach(c -> body.getChildren().add(candidate(c,
            "Reassign to " + c.registration(), "btn-blue",
            () -> Ui.act(() -> app.trips.reassign(trip.id, c.vehicleId(), c.driverId(), "Recommended replacement"),
                "Remaining stops moved to " + c.registration() + ".", this::load))));
        ComboBox<String> vehicle = new ComboBox<>();
        ComboBox<String> driver = new ComboBox<>();
        Map<String, Long> vIds = new HashMap<>();
        Map<String, Long> dIds = new HashMap<>();
        String curV = trip.vehicle.registration + " (current)";
        String curD = trip.driver.fullName + " (current)";
        vIds.put(curV, trip.vehicleId);
        dIds.put(curD, trip.driverId);
        vehicle.getItems().add(curV);
        driver.getItems().add(curD);
        for (var c : rec.candidates()) {
            String v = c.registration() + " · " + c.capacityKg() + " kg";
            vIds.put(v, c.vehicleId());
            vehicle.getItems().add(v);
            dIds.put(c.driverName(), c.driverId());
            driver.getItems().add(c.driverName());
        }
        vehicle.setValue(curV);
        driver.setValue(curD);
        TextField why = new TextField();
        why.setPromptText("e.g. Driver unwell");
        VBox manual = new VBox(8, Ui.field("Vehicle", vehicle, null), Ui.field("Driver", driver, null), Ui.field("Reason", why, null),
            Ui.btn("Reassign", null, () -> Ui.act(() -> app.trips.reassign(trip.id, vIds.get(vehicle.getValue()), dIds.get(driver.getValue()), why.getText()),
                "Trip reassigned.", this::load), "btn-sm"));
        TitledPane choose = new TitledPane("Choose manually", manual);
        choose.setExpanded(false);
        body.getChildren().add(choose);
        if (!rec.excluded().isEmpty()) {
            VBox x = new VBox(2);
            rec.excluded().forEach(e -> x.getChildren().add(Ui.wrap(e, "small", "muted")));
            TitledPane ex = new TitledPane(rec.excluded().size() + " vehicles excluded", x);
            ex.setExpanded(false);
            body.getChildren().add(ex);
        }
        return Ui.panel("Reassign", Ui.small(rec.remainingWeightKg() + " kg remaining"), body);
    }

    /** One recommended truck and driver with the reasons it was ranked there. */
    static Node candidate(RecommendationService.Candidate c, String buttonText, String buttonStyle, Runnable onPick) {
        HBox head = new HBox(8, Ui.plate(c.registration()), Ui.label(c.driverName(), "strong"), Ui.gridRef(c.grid()));
        head.setAlignment(Pos.CENTER_LEFT);
        VBox why = new VBox(2);
        c.reasons().forEach(r -> why.getChildren().add(Ui.wrap("• " + r, "small", "ink-2")));
        why.setStyle("-fx-padding: 0 0 4 12;");
        VBox box = new VBox(4, head, why, Ui.btn(buttonText, null, onPick, "btn-sm", buttonStyle));
        box.getStyleClass().add("candidate");
        return box;
    }

    private Node adjustPanel(Trip trip) {
        javafx.scene.control.Spinner<Integer> minutes = new javafx.scene.control.Spinner<>(-120, 600, trip.delayAdjustMin, 5);
        minutes.setEditable(true);
        minutes.setPrefWidth(110);
        TextField note = new TextField();
        note.setPromptText("Driver reports traffic at Ladhowal");
        HBox fields = new HBox(12, Ui.field("Minutes", minutes, null), Ui.field("Note", note, null));
        HBox.setHgrow(fields.getChildren().get(1), Priority.ALWAYS);
        VBox body = Ui.body(fields, Ui.btn("Save adjustment", null, () -> Ui.act(() -> app.trips.adjustDelay(trip.id, minutes.getValue(), note.getText()),
            "ETA adjusted by " + Fmt.delta(minutes.getValue()) + ".", this::load), "btn-sm"));
        return Ui.panel("Adjust ETA", null, body);
    }

    private Node routesPanel(List<RouteVersion> routes) {
        VBox body = Ui.body();
        if (routes.isEmpty()) {
            body.getChildren().add(Ui.small("Route geometry is not stored for historical trips."));
        }
        for (int i = 0; i < routes.size(); i++) {
            RouteVersion r = routes.get(i);
            HBox headLine = new HBox(8, Ui.label("v" + r.versionNo + (r.active ? " · active" : ""), "t-head"), Ui.grow(), Ui.small(Fmt.km(r.distanceM)));
            VBox text = new VBox(2, headLine, Ui.wrap(r.reason + " · " + Fmt.when(r.createdAt) + " · " + (r.createdBy == null ? "system" : r.createdBy)
                + (r.estimated ? " · straight-line estimate" : ""), "t-meta"));
            HBox.setHgrow(text, Priority.ALWAYS);
            body.getChildren().add(TowerScreen.timelineItem(text, r.active ? StopStatus.ARRIVED : StopStatus.COMPLETED, false, i == routes.size() - 1, false));
        }
        return Ui.panel("Route versions", null, body);
    }

    private Node assignmentsPanel(List<TripDao.Assignment> list) {
        VBox body = Ui.body();
        for (int i = 0; i < list.size(); i++) {
            TripDao.Assignment a = list.get(i);
            HBox headLine = new HBox(6, Ui.plate(a.registration()), Ui.label(a.driver(), "t-head"));
            headLine.setAlignment(Pos.CENTER_LEFT);
            VBox text = new VBox(2, headLine, Ui.wrap(a.reason() + " · " + Fmt.when(a.at()) + " · " + (a.by() == null ? "system" : a.by()), "t-meta"));
            body.getChildren().add(TowerScreen.timelineItem(text, StopStatus.COMPLETED, false, i == list.size() - 1, false));
        }
        return Ui.panel("Assignments", null, body);
    }

    private Node historyPanel(List<LogDao.RiskEval> risk) {
        VBox body = Ui.body();
        for (LogDao.RiskEval e : risk) {
            HBox row = new HBox(10, Ui.label(Fmt.time(e.at()), "small"), Ui.light(e.band(), e.score()),
                Ui.wrap(e.reasons().lines().findFirst().orElse(""), "small"));
            row.setAlignment(Pos.CENTER_LEFT);
            body.getChildren().add(row);
        }
        return Ui.panel("Status history", null, body);
    }
}
