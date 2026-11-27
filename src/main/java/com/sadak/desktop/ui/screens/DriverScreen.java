package com.sadak.desktop.ui.screens;

import com.sadak.desktop.SadakApp;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.model.User;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.ui.Dialogs;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The driver's phone screen: the next stop, recording deliveries, and reporting a breakdown. */
public class DriverScreen extends Screen {

    private final User user;
    private final VBox content = new VBox(12);
    private String typedRecipient = "";

    public DriverScreen(User user) {
        this.user = user;
    }

    @Override
    public Node build() {
        Label brand = Ui.label("SADAK", "sheet-title");
        brand.setStyle("-fx-text-fill: #fbfbf6;");
        Label name = Ui.label(user.fullName, "small");
        name.setStyle("-fx-text-fill: #e9ebdc;");
        Label out = Ui.label("Sign out", "small");
        out.setStyle("-fx-text-fill: #fbfbf6; -fx-underline: true; -fx-cursor: hand;");
        out.setOnMouseClicked(e -> {
            dispose();
            SadakApp.signOut();
        });
        HBox top = new HBox(10, new VBox(0, brand, name), Ui.grow(), out);
        top.getStyleClass().add("phone-top");
        top.setAlignment(Pos.CENTER_LEFT);
        content.setStyle("-fx-padding: 0 14 0 14;");
        VBox phone = new VBox(12, top, content);
        phone.getStyleClass().add("phone");
        phone.setMaxWidth(420);
        phone.setPrefWidth(420);
        StackPane center = new StackPane(phone);
        center.setAlignment(Pos.TOP_CENTER);
        center.setStyle("-fx-padding: 24 16 32 16; -fx-background-color: -ground;");
        ScrollPane sp = new ScrollPane(center);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("page-scroll");
        load();
        onEach(Events.TripChanged.class, e -> currentTrip == null || e.tripId() == currentTrip, e -> load());
        every(30, () -> {
            if (currentTrip == null) {
                load();
            }
        });
        return sp;
    }

    private record Data(Trip trip, Map<Long, List<Shipment>> byStop) {
    }

    private long driverId() {
        return user.driverId != null ? user.driverId : Db.read(() -> app.driverDao.byUser(user.id).orElseThrow().id);
    }

    private void load() {
        Ui.load(() -> Db.read(() -> {
            Optional<Trip> t = app.tripDao.liveForDriver(driverId());
            if (t.isEmpty()) {
                return new Data(null, Map.of());
            }
            Map<Long, List<Shipment>> byStop = new HashMap<>();
            for (Shipment s : app.shipmentDao.byTrip(t.get().id)) {
                if (s.stopId != null) {
                    byStop.computeIfAbsent(s.stopId, k -> new java.util.ArrayList<>()).add(s);
                }
            }
            return new Data(t.get(), byStop);
        }), this::render);
    }

    private volatile Long currentTrip;

    private void render(Data d) {
        content.getChildren().clear();
        Trip trip = d.trip();
        currentTrip = trip == null ? null : trip.id;
        if (trip == null) {
            content.getChildren().add(card(Ui.label("No trip assigned", "phone-big"), Ui.muted("When dispatch plans a trip for you, it appears here.")));
            return;
        }
        long notes = d.byStop().values().stream().flatMap(List::stream).filter(s -> s.customerNote != null && !s.status.isFinal()).count();
        HBox head = new HBox(10, Ui.label(trip.code, "phone-big"), Ui.grow(), Ui.plate(trip.vehicle.registration));
        head.setAlignment(Pos.CENTER_LEFT);
        content.getChildren().addAll(head, Ui.muted(trip.warehouse.name + " · " + trip.completedStopCount() + " of " + trip.stops.size() + " stops done"));
        if (notes > 0) {
            content.getChildren().add(Ui.tag(notes + " note" + (notes == 1 ? "" : "s") + " from customers on this trip", "ochre"));
        }
        if (trip.status == TripStatus.PLANNED) {
            Button start = Ui.btn("Start trip", "play", () -> Ui.act(() -> app.trips.start(trip.id), "Trip started. Drive safe.", this::load), "btn-primary");
            start.setMaxWidth(Double.MAX_VALUE);
            start.setPrefHeight(44);
            content.getChildren().add(card(Ui.label("Ready to go?", "h2"),
                Ui.wrap("Planned departure " + Fmt.time(trip.plannedStart) + " from " + trip.warehouse.name + ".", "muted"), start));
        }
        TripStop next = trip.nextOpenStop().orElse(null);
        if (trip.status == TripStatus.IN_PROGRESS && next != null) {
            content.getChildren().add(nextStop(trip, next, d.byStop().getOrDefault(next.id, List.of())));
        }
        VBox all = new VBox(8, Ui.label("All stops", "h2"));
        for (TripStop s : trip.stops) {
            List<Shipment> list = d.byStop().getOrDefault(s.id, List.of());
            boolean note = !s.status.isDone() && list.stream().anyMatch(x -> x.customerNote != null);
            HBox line = new HBox(8, Ui.wrap(s.seq + ". " + s.name + (note ? " · ✉ customer note" : ""), "t-head"), Ui.grow(),
                Ui.small(s.actualArrival != null ? Fmt.time(s.actualArrival) : Fmt.time(s.eta)));
            VBox text = new VBox(2, line, Ui.label(s.status.label(), "t-meta"));
            HBox.setHgrow(text, Priority.ALWAYS);
            all.getChildren().add(TowerScreen.timelineItem(text, s.status, s == next, s == trip.stops.get(trip.stops.size() - 1), false));
        }
        content.getChildren().add(card(all));
        if (trip.status == TripStatus.IN_PROGRESS) {
            TextField what = new TextField();
            what.setPromptText("What's wrong (optional)");
            Button report = Ui.btn("Report breakdown", "wrench", () -> {
                if (Dialogs.confirm("Report a breakdown", "Tell dispatch the vehicle has broken down? They will send a replacement truck.")) {
                    Ui.act(() -> app.trips.reportBreakdown(trip.id, what.getText()), "Breakdown reported. Dispatch is sending help.", this::load);
                }
            }, "btn-danger");
            report.setMaxWidth(Double.MAX_VALUE);
            content.getChildren().add(card(Ui.label("Problem with the vehicle?", "h2"), what, report));
        }
        if (trip.vehicle.simulated) {
            content.getChildren().add(Ui.wrap("This demo vehicle is moved by the simulator. Arrival is detected automatically; you confirm each delivery here.", "small", "muted"));
        }
    }

    private Node nextStop(Trip trip, TripStop next, List<Shipment> list) {
        VBox card = new VBox(8);
        card.getStyleClass().add("phone-card");
        card.getChildren().addAll(Ui.caps(next.status == StopStatus.ARRIVED ? "You are here" : "Next stop"),
            Ui.wrap(next.seq + ". " + next.name, "h2"), Ui.small(next.address));
        HBox figures = new HBox(18, figure(Fmt.time(next.eta), "ETA"));
        if (!list.isEmpty()) {
            figures.getChildren().add(figure(Fmt.time(list.get(0).deadline), "Due by"));
        }
        Label sq = Ui.label(GridReference.of(next.lat, next.lng), "phone-big", "grid-ref");
        figures.getChildren().add(new VBox(0, sq, Ui.small("Square")));
        card.getChildren().add(figures);
        for (Shipment s : list) {
            HBox line = new HBox(8, new VBox(1, Ui.label(s.trackingNo, "strong"), Ui.small(s.recipientName + " · " + s.weightKg + " kg")), Ui.grow());
            if (s.recipientPhone != null) {
                line.getChildren().add(Ui.link("Call", () -> Ui.toast("Call " + s.recipientName, s.recipientPhone, null)));
            }
            card.getChildren().add(line);
            if (s.customerNote != null) {
                VBox note = new VBox(2, Ui.label("Note from customer", "field-label"), Ui.wrap(s.customerNote));
                note.setStyle("-fx-background-color: -ochre-tint; -fx-padding: 8 10 8 10; -fx-border-color: #d9c67c;");
                card.getChildren().add(note);
            }
        }
        if (next.kind == TripStop.Kind.TRANSFER) {
            card.getChildren().add(Ui.wrap("Collect the cargo from the broken-down vehicle here, then continue.", "strong"));
        }
        if (next.status == StopStatus.PENDING) {
            Button arrived = Ui.btn("I've arrived", "map-pin", () -> Ui.act(() -> app.trips.arrive(trip.id, next.id), "Arrival recorded.", this::load));
            arrived.setMaxWidth(Double.MAX_VALUE);
            card.getChildren().add(arrived);
        }
        if (next.kind == TripStop.Kind.DELIVERY) {
            TextField recipient = new TextField(typedRecipient);
            recipient.setPromptText("Name of the person who signed");
            recipient.textProperty().addListener((o, a, b) -> typedRecipient = b);
            TextField note = new TextField();
            note.setPromptText("Left with shop owner");
            Button delivered = Ui.btn("Delivered", null, () -> Ui.act(() -> app.trips.completeStop(trip.id, next.id, recipient.getText(), note.getText(), null),
                "Delivery recorded.", () -> {
                    typedRecipient = "";
                    load();
                }), "btn-primary");
            delivered.setMaxWidth(Double.MAX_VALUE);
            delivered.setPrefHeight(44);
            ComboBox<String> reason = new ComboBox<>(FXCollections.observableArrayList("Recipient not available", "Shop closed",
                "Address not found", "Refused by recipient", "Payment not ready", "Access road blocked"));
            reason.setValue("Recipient not available");
            reason.setMaxWidth(Double.MAX_VALUE);
            Button failed = Ui.btn("Record failed delivery", null, () -> Ui.act(() -> app.trips.failStop(trip.id, next.id, reason.getValue()),
                "Failed delivery recorded.", this::load), "btn-danger");
            TitledPane couldnt = new TitledPane("Couldn't deliver", new VBox(8, Ui.field("What happened", reason, null), failed));
            couldnt.setExpanded(false);
            card.getChildren().addAll(Ui.field("Received by", recipient, null), Ui.field("Note (optional)", note, null), delivered, couldnt);
        } else {
            Button collected = Ui.btn("Cargo collected", null, () -> Ui.act(() -> app.trips.completeTransfer(trip.id, next.id), "Cargo collected.", this::load), "btn-primary");
            collected.setMaxWidth(Double.MAX_VALUE);
            card.getChildren().add(collected);
        }
        return card;
    }

    private static Node figure(String value, String label) {
        return new VBox(0, Ui.label(value, "phone-big", "figure"), Ui.small(label));
    }

    private static VBox card(Node... nodes) {
        VBox v = new VBox(8, nodes);
        v.getStyleClass().add("phone-card");
        return v;
    }
}
