package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Complaint;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/** One complaint: what the customer said, the parcel and its trip, and how to answer. */
public class ComplaintScreen extends Screen {

    private final long complaintId;
    private final StackPane holder = new StackPane();

    public ComplaintScreen(long complaintId) {
        this.complaintId = complaintId;
    }

    @Override
    public String navKey() {
        return shell().user().isWarehouse() ? "desk" : "incidents";
    }

    private record Data(Complaint c, Shipment s, Trip trip) {
    }

    @Override
    public Node build() {
        holder.getChildren().setAll(Ui.empty(null, "Loading…"));
        load();
        return holder;
    }

    private void load() {
        Ui.load(() -> Db.read(() -> {
            Complaint c = app.complaintDao.get(complaintId);
            Shipment s = app.shipmentDao.get(c.shipmentId);
            Trip t = s.tripId == null ? null : app.tripDao.get(s.tripId);
            return new Data(c, s, t);
        }), this::render);
    }

    private void render(Data d) {
        Complaint c = d.c();
        Shipment s = d.s();
        Trip trip = d.trip();
        boolean desk = shell().user().isWarehouse();
        Label back = Ui.label("← Complaints", "back-link");
        back.setOnMouseClicked(e -> back());
        HBox title = new HBox(10, Ui.label("Customer complaint: " + c.category.label().toLowerCase(), "page-title"), ComplaintsScreen.status(c));
        title.setAlignment(Pos.CENTER_LEFT);
        VBox head = new VBox(4, back, Ui.label(c.code + " · " + s.originName, "caps"), title, Ui.muted("Reported " + Fmt.dateTime(c.createdAt)));

        TripStop stop = trip == null || s.stopId == null ? null : trip.stops.stream().filter(x -> x.id == s.stopId).findFirst().orElse(null);
        List<Object> kv = new ArrayList<>(List.of(
            "Call back", Ui.label(c.callbackPhone, "strong"),
            "Parcel", Ui.link(s.trackingNo + " · " + s.status.label(), () -> go(new ShipmentScreen(s.id))),
            "Recipient", s.recipientName + " · " + s.destName,
            "Due by", Fmt.dateTime(s.deadline)));
        if (trip != null) {
            kv.addAll(List.of("Trip", desk ? Ui.label(trip.code + " · " + trip.vehicle.registration + (stop != null ? " · stop " + stop.seq : ""), "fact-value")
                : Ui.link(trip.code + " · " + trip.vehicle.registration + (stop != null ? " · stop " + stop.seq : ""), () -> go(new TripScreen(trip.id))),
                "Driver", trip.driver.fullName + " · " + trip.driver.phone));
        }
        if (s.customerNote != null) {
            kv.addAll(List.of("Their note", "“" + s.customerNote + "”"));
        }
        if (s.failureReason != null) {
            kv.addAll(List.of("Failed attempt", s.failureReason));
        }
        VBox said = Ui.body(Ui.wrap("“" + c.message + "”"), Ui.facts(kv.toArray()));
        if (c.reply != null) {
            VBox reply = new VBox(4, Ui.label("Reply shown to the customer", "field-label"), Ui.wrap(c.reply),
                Ui.small(Fmt.dateTime(c.resolvedAt) + " · " + c.handledBy));
            reply.getStyleClass().add("trk-reply");
            said.getChildren().add(reply);
        }
        VBox left = Ui.panel("What the customer said", null, said);
        HBox.setHgrow(left, Priority.ALWAYS);
        VBox right = new VBox(16);
        if (c.isOpen()) {
            VBox body = Ui.body();
            if (c.status == Complaint.Status.NEW) {
                body.getChildren().addAll(Ui.btn("I'm on it", "hand", () -> Ui.act(() -> app.help.take(complaintId), "The customer sees \"Being looked at\".", this::load), "btn-primary"),
                    Ui.small("The customer sees \"Being looked at\"."));
            }
            TextArea reply = new TextArea();
            reply.setPromptText("What you found and what happens next");
            reply.setPrefRowCount(4);
            reply.setWrapText(true);
            body.getChildren().addAll(Ui.field("Reply to the customer", reply, "Shown on their tracking page."),
                Ui.btn("Reply & resolve", null, () -> Ui.act(() -> app.help.resolve(complaintId, reply.getText()), "Complaint resolved.", this::load), "btn-primary"));
            if (desk && !c.sentToDispatch) {
                TextField note = new TextField();
                note.setPromptText("e.g. driver isn't answering");
                body.getChildren().addAll(Ui.field("Need dispatch? (optional note)", note, null),
                    Ui.btn("Send to dispatch", null, () -> Ui.act(() -> app.help.sendToDispatch(complaintId, note.getText()), "Sent to dispatch.", this::load), "btn-quiet"));
            }
            right.getChildren().add(Ui.panel("Handle it", null, body));
        }
        right.setMinWidth(380);
        right.setPrefWidth(380);
        right.setMaxWidth(380);
        holder.getChildren().setAll(Ui.page(head, new HBox(16, left, right)));
    }
}
