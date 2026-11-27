package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.live.RiskAssessment;
import com.sadak.desktop.live.TripSummary;
import com.sadak.desktop.model.Incident;
import com.sadak.desktop.model.IncidentAction;
import com.sadak.desktop.model.IncidentType;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.service.RecommendationService;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/** One incident: what's wrong, its timeline, and the one main fix (plus more actions out of the way). */
public class IncidentScreen extends Screen {

    private final long incidentId;
    private final StackPane holder = new StackPane();

    public IncidentScreen(long incidentId) {
        this.incidentId = incidentId;
    }

    @Override
    public String navKey() {
        return "incidents";
    }

    private record Data(Incident incident, List<IncidentAction> actions, Trip trip, RecommendationService.Recommendation rec) {
    }

    @Override
    public Node build() {
        holder.getChildren().setAll(Ui.empty(null, "Loading incident…"));
        load();
        onEach(Events.IncidentChanged.class, e -> e.incidentId() == incidentId, e -> load());
        return holder;
    }

    private void load() {
        Ui.load(() -> Db.read(() -> {
            Incident i = app.incidentDao.get(incidentId);
            Trip trip = i.tripId == null ? null : app.tripDao.get(i.tripId);
            RecommendationService.Recommendation rec = trip != null && trip.status.isLive() && i.status.isOpen()
                ? app.recommendations.forTrip(trip.id) : null;
            return new Data(i, app.incidentDao.actions(incidentId), trip, rec);
        }), this::render);
    }

    private void render(Data d) {
        Incident i = d.incident();
        Trip trip = d.trip();
        TripSummary live = trip == null ? null : app.monitoring.summary(trip.id);

        HBox title = new HBox(10, Ui.label(i.type.label() + (trip != null ? " · " + trip.code : ""), "page-title"), Ui.incidentStatus(i.status));
        title.setAlignment(Pos.CENTER_LEFT);
        HBox sub = new HBox(8, Ui.wrap(i.title, "page-sub"));
        if (i.conditionCleared && i.status.isOpen()) {
            sub.getChildren().add(Ui.tag("The problem has gone away", "green"));
        }
        Label back = Ui.label("← All incidents", "back-link");
        back.setOnMouseClicked(e -> back());
        HBox actions = new HBox(8);
        if (i.status == com.sadak.desktop.model.IncidentStatus.DETECTED) {
            actions.getChildren().add(Ui.btn("I'm on it", "hand", () -> Ui.act(() -> app.incidents.acknowledge(incidentId),
                "It's yours: the incident shows as Being handled.", this::load), "btn-primary"));
        }
        HBox head = new HBox(16, new VBox(4, back, title, sub), Ui.grow(), actions);
        head.setAlignment(Pos.BOTTOM_LEFT);

        List<Node> cells = new ArrayList<>();
        cells.add(Ui.legendCell(Ui.legendFigure(Fmt.time(i.detectedAt)), "Opened", Ui.legendNote(i.code + " · " + Fmt.day(i.detectedAt))));
        cells.add(Ui.legendCell(Ui.legendFigure(Fmt.duration(i.openFor(app.clock.now()))), i.status.isOpen() ? "Open for" : "Took",
            Ui.legendNote("last seen " + Fmt.time(i.lastDetectedAt) + " · seen " + i.detectionCount + "×")));
        Label owner = Ui.legendFigure(i.ownerUsername == null ? "—" : i.ownerUsername);
        owner.setStyle("-fx-font-size: 26px;");
        cells.add(Ui.legendCell(owner, "Handled by", Ui.legendNote(i.acknowledgedAt != null ? "since " + Fmt.time(i.acknowledgedAt) : "nobody yet")));
        if (trip != null) {
            Label code = Ui.legendFigure(trip.code);
            code.setStyle("-fx-font-size: 26px; -fx-cursor: hand;");
            code.setOnMouseClicked(e -> go(new TripScreen(trip.id)));
            VBox c = Ui.legendCell(code, "", Ui.legendNote(trip.driver.fullName + " · " + trip.driver.phone));
            c.getChildren().set(1, Ui.plate(trip.vehicle.registration));
            cells.add(c);
        }

        VBox left = new VBox(16);
        if (live != null || i.details != null) {
            VBox body = Ui.body();
            if (live == null) {
                body.getChildren().add(Ui.wrap(i.details));
            } else {
                if (live.reasons().isEmpty()) {
                    body.getChildren().add(Ui.muted("Nothing any more: the trip is on track."));
                }
                for (RiskAssessment.Contribution r : live.reasons()) {
                    body.getChildren().add(TripScreen.reason("+" + r.points(), r.watch() ? "band-MEDIUM" : "band-HIGH", r.label(), r.detail()));
                }
                body.getChildren().add(Ui.wrap(live.condition() + " · square " + live.grid() + " · next stop " + (live.nextStop() == null ? "—" : live.nextStop())
                    + " at " + Fmt.time(live.nextEta()) + " · risk points " + live.riskScore(), "small", "muted"));
            }
            left.getChildren().add(Ui.panel("What's wrong with the trip", live != null ? Ui.small("live") : null, body));
        }
        left.getChildren().add(timeline(i, d.actions()));
        HBox.setHgrow(left, Priority.ALWAYS);

        VBox right = new VBox(16);
        if (i.status.isOpen()) {
            right.getChildren().add(fixPanel(i, trip, d.rec()));
            if (trip != null && trip.status.isLive()) {
                right.getChildren().add(morePanel(i, trip));
            }
        } else {
            right.getChildren().add(Ui.panel("Closed", null, Ui.body(Ui.wrap(i.resolution),
                Ui.small(Fmt.dateTime(i.resolvedAt) + " · " + (i.ownerUsername == null ? "automatically" : i.ownerUsername)))));
        }
        right.setMinWidth(380);
        right.setPrefWidth(380);
        right.setMaxWidth(380);
        holder.getChildren().setAll(Ui.page(head, Ui.legendStrip(cells), new HBox(16, left, right)));
    }

    private Node timeline(Incident i, List<IncidentAction> actions) {
        VBox body = Ui.body();
        int total = actions.size() + 1;
        body.getChildren().add(TowerScreen.timelineItem(entry("Opened", Fmt.when(i.detectedAt), i.type.label()), StopStatus.FAILED, false, total == 1, false));
        for (int k = 0; k < actions.size(); k++) {
            IncidentAction a = actions.get(k);
            boolean closed = a.kind == IncidentAction.Kind.RESOLVED;
            body.getChildren().add(TowerScreen.timelineItem(entry(closed ? "Closed" : a.kind.label(), Fmt.when(a.performedAt),
                a.actor + (a.note != null ? " — " + a.note : "")), closed ? StopStatus.COMPLETED : StopStatus.ARRIVED, false, k == actions.size() - 1, false));
        }
        return Ui.panel("Timeline", null, body);
    }

    private Node entry(String what, String when, String meta) {
        HBox head = new HBox(8, Ui.label(what, "t-head"), Ui.grow(), Ui.small(when));
        VBox v = new VBox(2, head, Ui.wrap(meta, "t-meta"));
        HBox.setHgrow(v, Priority.ALWAYS);
        return v;
    }

    private Node fixPanel(Incident i, Trip trip, RecommendationService.Recommendation rec) {
        VBox body = Ui.body();
        if (i.type == IncidentType.SLA_RISK) {
            body.getChildren().addAll(
                Ui.wrap("Each late parcel on this trip gets a new promised time: its expected arrival, rounded up to the next quarter hour. Customers see it on their tracking page, and the incident closes.", "small"),
                Ui.btn("Give customer a new time", "clock", () -> Ui.actWith(() -> app.incidents.giveNewTime(incidentId), this::load), "btn-fix"));
        }
        if (i.type.callsDriver() && trip != null) {
            TextArea said = new TextArea();
            said.setPromptText("Stuck behind a tractor convoy near Ajitwal, moving again in 10 min");
            said.setPrefRowCount(3);
            said.setWrapText(true);
            body.getChildren().addAll(
                Ui.btn("Call " + trip.driver.fullName, "phone", () -> Ui.toast("Call " + trip.driver.fullName, trip.driver.phone, null), "btn-fix"),
                Ui.small(trip.driver.phone),
                Ui.field("What did they say?", said, null),
                Ui.btn("Save and close", null, () -> Ui.act(() -> app.incidents.driverCalled(incidentId, said.getText()),
                    "Call recorded and incident closed.", this::load), "btn-sm", "btn-primary"));
        }
        if (i.type == IncidentType.BREAKDOWN) {
            if (rec != null && !rec.candidates().isEmpty()) {
                body.getChildren().add(Ui.wrap("The replacement first collects the cargo from the broken-down truck, then carries on with the remaining stops.", "small"));
                for (int k = 0; k < Math.min(3, rec.candidates().size()); k++) {
                    var c = rec.candidates().get(k);
                    Node card = TripScreen.candidate(c, "Send " + c.registration(), k == 0 ? "btn-fix" : "btn-quiet",
                        () -> Ui.actWith(() -> app.incidents.sendReplacement(incidentId, c.vehicleId(), c.driverId()), this::load));
                    if (k == 0) {
                        ((HBox) ((VBox) card).getChildren().get(0)).getChildren().add(Ui.tag("best match", "blue"));
                    }
                    body.getChildren().add(card);
                }
            } else {
                body.getChildren().add(Ui.wrap("No free truck with a driver can take this load right now. Try again shortly, or close with a note.", "small", "muted"));
            }
        }
        TextField note = new TextField();
        note.setPromptText("What was done");
        HBox.setHgrow(note, Priority.ALWAYS);
        Button close = Ui.btn("Close", null, () -> Ui.act(() -> app.incidents.resolve(incidentId, note.getText()), "Incident closed.", this::load), "btn-sm");
        VBox closeNote = new VBox(4, Ui.label("Or close with a note", "field-label"), new HBox(8, note, close));
        closeNote.setStyle("-fx-padding: 14 0 0 0; -fx-border-color: -rule-soft transparent transparent transparent;");
        body.getChildren().add(closeNote);
        VBox panel = Ui.panel(i.type.fix(), null, body);
        panel.getStyleClass().add("fix-panel");
        return panel;
    }

    private Node morePanel(Incident i, Trip trip) {
        VBox body = Ui.body();
        Spinner<Integer> minutes = new Spinner<>(-120, 600, 15, 5);
        minutes.setEditable(true);
        minutes.setPrefWidth(90);
        TextField why = new TextField();
        why.setPromptText("Reason");
        HBox.setHgrow(why, Priority.ALWAYS);
        body.getChildren().add(new VBox(4, Ui.wrap("Shift the expected times (minutes added to every remaining stop)", "field-label"),
            new HBox(8, minutes, why, Ui.btn("Apply", null, () -> Ui.act(() -> app.incidents.adjustEta(incidentId, minutes.getValue(), why.getText()),
                "ETA adjusted by " + Fmt.delta(minutes.getValue()) + ".", this::load), "btn-sm"))));
        if (trip.status == TripStatus.IN_PROGRESS) {
            body.getChildren().add(Ui.btn("Recalculate route from where the truck is", "route",
                () -> Ui.act(() -> app.incidents.recalculate(incidentId), "Route recalculated.", this::load), "btn-sm"));
            ComboBox<TripStop> stop = new ComboBox<>(FXCollections.observableArrayList(
                trip.stops.stream().filter(s -> !s.status.isDone() && s.kind == TripStop.Kind.DELIVERY).toList()));
            stop.setConverter(TripsScreen.conv(s -> s == null ? "" : s.seq + ". " + s.name));
            if (!stop.getItems().isEmpty()) {
                stop.setValue(stop.getItems().get(0));
            }
            ComboBox<String> reason = new ComboBox<>(FXCollections.observableArrayList("Recipient not available", "Shop closed",
                "Address not found", "Refused by recipient", "Access road blocked"));
            reason.setValue("Recipient not available");
            HBox.setHgrow(reason, Priority.ALWAYS);
            reason.setMaxWidth(Double.MAX_VALUE);
            body.getChildren().add(new VBox(4, Ui.label("Record a delivery that can't happen", "field-label"), stop,
                new HBox(8, reason, Ui.btn("Record", null, () -> {
                    if (stop.getValue() != null) {
                        Ui.act(() -> app.incidents.failStop(incidentId, stop.getValue().id, reason.getValue()), "Delivery marked as failed.", this::load);
                    }
                }, "btn-sm", "btn-danger"))));
        }
        TextField note = new TextField();
        HBox.setHgrow(note, Priority.ALWAYS);
        body.getChildren().add(new VBox(4, Ui.label("Add a note without closing", "field-label"),
            new HBox(8, note, Ui.btn("Add", null, () -> Ui.act(() -> app.incidents.addNote(incidentId, note.getText()), "Note added.", this::load), "btn-sm"))));
        TitledPane more = new TitledPane("More actions", body);
        more.setExpanded(false);
        return more;
    }
}
