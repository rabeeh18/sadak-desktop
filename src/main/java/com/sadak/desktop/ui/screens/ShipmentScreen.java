package com.sadak.desktop.ui.screens;

import com.sadak.desktop.SadakApp;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Complaint;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.ui.Dialogs;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.List;

/** One parcel: where it goes, its trip and stop, and its status history. */
public class ShipmentScreen extends Screen {

    private final long shipmentId;
    private final StackPane holder = new StackPane();

    public ShipmentScreen(long shipmentId) {
        this.shipmentId = shipmentId;
    }

    @Override
    public String navKey() {
        return shell().user().isWarehouse() ? "desk-shipments" : "shipments";
    }

    private record Data(Shipment s, Trip trip, List<LogDao.StatusChange> history, List<Complaint> complaints) {
    }

    @Override
    public Node build() {
        holder.getChildren().setAll(Ui.empty(null, "Loading…"));
        load();
        return holder;
    }

    private void load() {
        Ui.load(() -> Db.read(() -> {
            Shipment s = app.shipmentDao.get(shipmentId);
            Trip trip = s.tripId == null ? null : app.tripDao.get(s.tripId);
            return new Data(s, trip, app.logDao.historyOf(LogDao.SHIPMENT, shipmentId), app.complaintDao.forShipment(shipmentId));
        }), this::render);
    }

    private void render(Data d) {
        Shipment s = d.s();
        Label back = Ui.label("← Shipments", "back-link");
        back.setOnMouseClicked(e -> back());
        HBox title = new HBox(10, Ui.label(s.trackingNo, "page-title"), Ui.shipmentStatus(s.status));
        title.setAlignment(Pos.CENTER_LEFT);
        HBox actions = new HBox(8);
        if (s.status == ShipmentStatus.FAILED) {
            actions.getChildren().add(Ui.btn("Re-queue for another attempt", null, () -> Ui.act(() -> app.shipments.requeue(shipmentId, "Re-queued by dispatcher"),
                "Back in the queue for planning.", this::load), "btn-primary"));
        }
        if (s.status == ShipmentStatus.CREATED || s.status == ShipmentStatus.FAILED) {
            actions.getChildren().add(Ui.btn("Cancel shipment", null, () -> {
                if (Dialogs.confirm("Cancel " + s.trackingNo, "Cancel this shipment?")) {
                    Ui.act(() -> app.shipments.cancel(shipmentId, "Cancelled by staff"), "Shipment cancelled.", this::load);
                }
            }, "btn-danger"));
        }
        actions.getChildren().add(Ui.btn("Public tracking page", "external-link", () -> SadakApp.track(s.trackingNo, s.destPin)));
        HBox head = new HBox(16, new VBox(4, back, title, Ui.wrap(s.destName + " · " + s.destAddress, "page-sub")), Ui.grow(), actions);
        head.setAlignment(Pos.BOTTOM_LEFT);

        Node tripLink;
        if (d.trip() != null) {
            tripLink = Ui.link(d.trip().code + " · " + d.trip().vehicle.registration, () -> go(new TripScreen(d.trip().id)));
        } else {
            tripLink = Ui.label("Not planned", "fact-value");
        }
        TripStop stop = d.trip() == null || s.stopId == null ? null : d.trip().stops.stream().filter(x -> x.id == s.stopId).findFirst().orElse(null);
        GridPane facts = Ui.facts(
            "Recipient", s.recipientName + (s.recipientPhone != null ? " · " + s.recipientPhone : ""),
            "PIN code", s.destPin,
            "Grid square", Ui.gridRef(GridReference.of(s.destLat, s.destLng)),
            "Ships from", s.originName,
            "Weight", s.weightKg + " kg",
            "Deliver by", Fmt.dateTime(s.deadline),
            "Delivered", s.deliveredAt != null ? Fmt.dateTime(s.deliveredAt) : "—",
            "Failure reason", s.failureReason == null ? "—" : s.failureReason,
            "Attempts", String.valueOf(s.attempts),
            "Trip", tripLink,
            "Stop", stop == null ? "—" : stop.seq + ". " + stop.name + " · ETA " + Fmt.time(stop.eta),
            "Customer note", s.customerNote == null ? "—" : s.customerNote);
        VBox left = Ui.panel("Shipment", null, Ui.body(facts));
        VBox history = Ui.body();
        if (d.history().isEmpty()) {
            history.getChildren().add(Ui.wrap("This shipment came from the historical demo data; its lifecycle was not recorded step by step.", "small", "muted"));
        }
        for (int i = 0; i < d.history().size(); i++) {
            LogDao.StatusChange h = d.history().get(i);
            HBox headLine = new HBox(8, Ui.label(Fmt.humanize(h.to()), "t-head"), Ui.grow(), Ui.small(Fmt.when(h.at())));
            VBox text = new VBox(2, headLine, Ui.wrap((h.reason() == null ? "" : h.reason()) + " · " + h.actor(), "t-meta"));
            HBox.setHgrow(text, Priority.ALWAYS);
            history.getChildren().add(TowerScreen.timelineItem(text, StopStatus.COMPLETED, false, i == d.history().size() - 1, false));
        }
        VBox right = new VBox(16, Ui.panel("Status history", null, history));
        if (!d.complaints().isEmpty()) {
            VBox c = Ui.body();
            for (Complaint cp : d.complaints()) {
                HBox line = new HBox(8, Ui.link(cp.code, () -> go(new ComplaintScreen(cp.id))), Ui.tag(cp.category.label(), "ink"),
                    Ui.tag(cp.status == Complaint.Status.RESOLVED ? "Resolved" : cp.status == Complaint.Status.NEW ? "New" : "Being handled",
                        cp.status == Complaint.Status.RESOLVED ? "green" : "red"));
                c.getChildren().addAll(line, Ui.wrap(cp.message, "small", "ink-2"));
            }
            right.getChildren().add(Ui.panel("Complaints", null, c));
        }
        GridPane two = new GridPane();
        two.setHgap(16);
        for (int i = 0; i < 2; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(50);
            two.getColumnConstraints().add(cc);
        }
        two.addRow(0, left, right);
        GridPane.setValignment(left, javafx.geometry.VPos.TOP);
        GridPane.setValignment(right, javafx.geometry.VPos.TOP);
        holder.getChildren().setAll(Ui.page(head, two));
    }
}
