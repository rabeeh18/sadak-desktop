package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Complaint;
import com.sadak.desktop.model.RiskBand;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.ui.Dialogs;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A warehouse desk: today's departures, parcels waiting, failed parcels coming back, complaints and notes. */
public class DeskScreen extends Screen {

    private final StackPane holder = new StackPane();

    @Override
    public String navKey() {
        return "desk";
    }

    private record Data(Warehouse w, List<Trip> departures, List<Shipment> waiting, List<Shipment> failed, long olderFailed,
                        List<Complaint> complaints, List<Shipment> notes, Map<Long, Trip> tripsById, Map<Long, Shipment> complaintParcels) {
    }

    @Override
    public Node build() {
        holder.getChildren().setAll(Ui.empty(null, "Loading the desk…"));
        load();
        on(Events.DeskChanged.class, e -> load());
        on(Events.TripsEvaluated.class, e -> { });
        every(20, this::load);
        return holder;
    }

    private long warehouseId() {
        return shell().user().warehouseId;
    }

    private void load() {
        long wid = warehouseId();
        Instant now = app.clock.now();
        Instant dayStart = Fmt.today().atStartOfDay(Fmt.ZONE).toInstant();
        Ui.load(() -> Db.read(() -> {
            Warehouse w = app.warehouseDao.get(wid);
            List<Trip> recent = app.tripDao.recent(dayStart.minus(Duration.ofHours(6)), null, wid, 60);
            List<Trip> departures = new ArrayList<>();
            Map<Long, Trip> byId = new HashMap<>();
            for (Trip t : recent) {
                app.tripDao.withStops(t);
                app.tripDao.withResources(t);
                byId.put(t.id, t);
                boolean today = !t.plannedStart.isBefore(dayStart) || t.status.isLive();
                if (today && t.status != TripStatus.CANCELLED) {
                    departures.add(t);
                }
            }
            departures.sort((a, b) -> a.plannedStart.compareTo(b.plannedStart));
            List<Shipment> waiting = app.shipmentDao.unplanned(wid);
            List<Shipment> failed = app.shipmentDao.search(null, ShipmentStatus.FAILED, wid, 200);
            List<Shipment> failedToday = failed.stream().filter(s -> s.createdAt != null).filter(s -> {
                Trip t = s.tripId == null ? null : byId.get(s.tripId);
                return t != null;
            }).toList();
            long older = failed.size() - failedToday.size();
            List<Complaint> complaints = app.complaintDao.forWarehouse(wid, 30);
            List<Shipment> notes = app.shipmentDao.search(null, null, wid, 400).stream()
                .filter(s -> s.customerNote != null && !s.status.isFinal() && s.status != ShipmentStatus.FAILED).toList();
            Map<Long, Shipment> parcels = new HashMap<>();
            for (Complaint c : complaints) {
                if (c.isOpen()) {
                    Shipment s = app.shipmentDao.get(c.shipmentId);
                    parcels.put(c.id, s);
                    if (s.tripId != null && !byId.containsKey(s.tripId)) {
                        byId.put(s.tripId, app.tripDao.get(s.tripId));
                    }
                }
            }
            return new Data(w, departures, waiting, failedToday, older, complaints, notes, byId, parcels);
        }), d -> render(d, now));
    }

    private void render(Data d, Instant now) {
        Warehouse w = d.w();
        VBox headLeft = new VBox(4, Ui.label(w.code + " · " + w.city, "caps"), Ui.label("Warehouse desk", "page-title"),
            Ui.muted("Today's departures, returns, and what customers are asking about. As of " + Fmt.time(now) + "."));
        boolean open = w.deskOpenAt(LocalTime.ofInstant(now, Fmt.ZONE));
        VBox phoneText = new VBox(1, Ui.small("Desk phone shown to customers"), Ui.label(w.deskPhone == null ? "Not set" : w.deskPhone, "desk-phone-no"));
        HBox phone = new HBox(12, phoneText);
        if (w.deskPhone != null) {
            phone.getChildren().add(Ui.tag((open ? "Open · " : "Closed · ") + w.deskOpens + "–" + w.deskCloses, open ? "green" : "ink"));
        }
        phone.getChildren().add(Ui.btn("Edit", null, () -> editPhone(w), "btn-sm", "btn-quiet"));
        phone.getStyleClass().add("desk-phone");
        HBox head = new HBox(16, headLeft, Ui.grow(), phone);
        head.setAlignment(Pos.BOTTOM_LEFT);

        long departed = d.departures().stream().filter(t -> t.actualStart != null).count();
        long dueSoon = d.waiting().stream().filter(s -> s.deadline.isBefore(now.plus(Duration.ofHours(4)))).count();
        long openComplaints = d.complaints().stream().filter(Complaint::isOpen).count();
        long newComplaints = d.complaints().stream().filter(c -> c.status == Complaint.Status.NEW).count();
        List<Node> cells = List.of(
            Ui.legendCell(Ui.legendFigure(String.valueOf(departed)), "Departed today", Ui.legendNote("of " + d.departures().size() + " on the board")),
            Ui.legendCell(tone(Ui.legendFigure(String.valueOf(d.waiting().size())), dueSoon > 0 ? "warn" : null), "Waiting to go out", Ui.legendNote(dueSoon + " due within 4 hours")),
            Ui.legendCell(tone(Ui.legendFigure(String.valueOf(d.failed().size())), d.failed().isEmpty() ? null : "warn"), "Coming back", Ui.legendNote("failed deliveries")),
            Ui.legendCell(tone(Ui.legendFigure(String.valueOf(openComplaints)), newComplaints > 0 ? "alert" : null), "Open complaints", Ui.legendNote(newComplaints + " not picked up")),
            Ui.legendCell(Ui.legendFigure(String.valueOf(d.notes().size())), "Notes from customers", Ui.legendNote("on parcels still to deliver")));

        VBox left = new VBox(16, departures(d), waiting(d, now), comingBack(d));
        VBox right = new VBox(16, complaints(d), notes(d));
        GridPane grid = new GridPane();
        grid.setHgap(16);
        ColumnConstraints a = new ColumnConstraints();
        a.setPercentWidth(57);
        ColumnConstraints b = new ColumnConstraints();
        b.setPercentWidth(43);
        grid.getColumnConstraints().addAll(a, b);
        grid.addRow(0, left, right);
        GridPane.setValignment(left, javafx.geometry.VPos.TOP);
        GridPane.setValignment(right, javafx.geometry.VPos.TOP);
        holder.getChildren().setAll(Ui.page(head, Ui.legendStrip(cells), grid));
    }

    private static Label tone(Label l, String tone) {
        if (tone != null) {
            l.getStyleClass().add(tone);
        }
        return l;
    }

    private void editPhone(Warehouse w) {
        TextField phone = new TextField(w.deskPhone == null ? "" : w.deskPhone);
        phone.setPromptText("0175 230 1234");
        TextField opens = new TextField(w.deskOpens == null ? "09:00" : w.deskOpens.toString());
        TextField closes = new TextField(w.deskCloses == null ? "19:00" : w.deskCloses.toString());
        if (Dialogs.form("Desk phone", "Save", Ui.field("Desk phone", phone, "Leave empty to hide it from customers"),
                new HBox(8, Ui.field("Opens", opens, null), Ui.field("Closes", closes, null)))) {
            Ui.act(() -> app.fleet.updateWarehouseDesk(w.id, phone.getText(), parse(opens.getText()), parse(closes.getText())), "Desk phone saved.", this::load);
        }
    }

    private static LocalTime parse(String s) {
        try {
            return LocalTime.parse(s.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Node departures(Data d) {
        if (d.departures().isEmpty()) {
            return Ui.panel("Today's departures", Ui.small("Live from the control tower"),
                Ui.empty("No departures yet today", "Trips planned from this warehouse appear here."));
        }
        TableView<Trip> t = Ui.table(null);
        t.getColumns().addAll(List.of(
            Ui.nodeCol("Trip", 100, x -> Ui.two(x.code, x.actualStart != null ? "left " + Fmt.time(x.actualStart) : "not left yet", "code")),
            Ui.nodeCol("Truck · driver", 170, x -> Ui.two(Ui.plate(x.vehicle.registration), x.driver.fullName)),
            Ui.nodeCol("Stops", 110, x -> {
                VBox v = new VBox(4, Ui.label(x.completedStopCount() + " of " + x.stops.size() + " done", "small"), Ui.progress(x.progressPercent()));
                return v;
            }),
            Ui.nodeCol("Status", 130, x -> {
                if (x.status == TripStatus.COMPLETED) {
                    return Ui.tag("Back " + Fmt.time(x.actualEnd), "green");
                }
                if (x.status == TripStatus.PLANNED) {
                    return x.riskBand == null || x.riskBand == RiskBand.LOW ? Ui.tag("Leaves " + Fmt.time(x.plannedStart), "ochre") : Ui.light(x.riskBand, x.riskScore);
                }
                var s = app.monitoring.summary(x.id);
                return s == null ? Ui.light(x.riskBand, x.riskScore) : Ui.light(s.riskBand(), s.riskScore());
            })));
        t.setItems(FXCollections.observableArrayList(d.departures()));
        Ui.fitRows(t, 14);
        return Ui.panel("Today's departures", Ui.small("Live from the control tower"), t);
    }

    private Node waiting(Data d, Instant now) {
        if (d.waiting().isEmpty()) {
            return Ui.panel("Waiting to go out", null, Ui.empty("Nothing waiting", "Booked parcels wait here until dispatch puts them on a trip."));
        }
        TableView<Shipment> t = Ui.table(s -> go(new ShipmentScreen(s.id)));
        t.getColumns().addAll(List.of(
            Ui.nodeCol("Parcel", 120, s -> Ui.two(s.trackingNo, s.weightKg + " kg", "code")),
            Ui.col("To", 200, s -> s.destName.split(" — ")[0] + " · " + s.destPin),
            Ui.col("Due by", 100, s -> Fmt.when(s.deadline)),
            Ui.nodeCol("", 80, s -> s.deadline.isBefore(now) ? Ui.tag("Overdue", "red")
                : s.deadline.isBefore(now.plusSeconds(3 * 3600)) ? Ui.tag("Tight", "ochre") : Ui.label(""))));
        t.setItems(FXCollections.observableArrayList(d.waiting().stream().limit(8).toList()));
        Ui.fitRows(t, 8);
        VBox box = new VBox(t);
        if (d.waiting().size() > 8) {
            Label more = Ui.small("+ " + (d.waiting().size() - 8) + " more");
            more.setStyle("-fx-padding: 8 16 8 16;");
            box.getChildren().add(more);
        }
        return Ui.panel("Waiting to go out", Ui.small("Ask dispatch to plan"), box);
    }

    private Node comingBack(Data d) {
        VBox body = new VBox();
        if (d.failed().isEmpty()) {
            body.getChildren().add(Ui.empty("Nothing coming back", "Parcels a driver couldn't deliver show up here."));
        }
        for (Shipment s : d.failed()) {
            Trip trip = s.tripId == null ? null : d.tripsById().get(s.tripId);
            VBox text = new VBox(2, new HBox(8, Ui.label(s.trackingNo, "strong"), Ui.small(s.destName.split(" — ")[0] + (trip != null ? " · on " + trip.code : ""))),
                Ui.wrap("“" + (s.failureReason == null ? "No reason given" : s.failureReason) + "”", "ink-2"),
                Ui.small((trip != null ? trip.driver.fullName + " · " : "") + "Attempt " + s.attempts));
            HBox.setHgrow(text, Priority.ALWAYS);
            HBox row = new HBox(10, text, Ui.btn("Rebook", null, () -> Ui.act(() -> app.shipments.requeue(s.id, "Rebooked by the desk"),
                s.trackingNo + " is back in the queue.", this::load), "btn-sm"));
            row.getStyleClass().add("cmp");
            body.getChildren().add(row);
        }
        if (d.olderFailed() > 0) {
            Label older = Ui.small(d.olderFailed() + " older failed parcel" + (d.olderFailed() == 1 ? "" : "s") + " still waiting for another attempt");
            older.setStyle("-fx-padding: 8 14 10 14;");
            body.getChildren().add(older);
        }
        return Ui.panel("Coming back", Ui.small("Failed deliveries, for another attempt"), body);
    }

    private Node complaints(Data d) {
        VBox body = new VBox();
        List<Complaint> open = d.complaints().stream().filter(Complaint::isOpen).toList();
        List<Complaint> resolved = d.complaints().stream().filter(c -> !c.isOpen()).limit(5).toList();
        if (open.isEmpty()) {
            body.getChildren().add(Ui.empty("No open complaints", "Problems customers report on the tracking page land here."));
        }
        for (Complaint c : open) {
            body.getChildren().add(card(c, d));
        }
        if (!resolved.isEmpty()) {
            VBox done = new VBox(4, Ui.caps("Recently resolved"));
            for (Complaint c : resolved) {
                done.getChildren().add(Ui.link(c.code + " · " + c.category.label() + " · " + Fmt.when(c.resolvedAt), () -> go(new ComplaintScreen(c.id))));
            }
            done.setStyle("-fx-padding: 10 14 10 14; -fx-background-color: -paper-2; -fx-border-color: -rule-soft transparent transparent transparent;");
            body.getChildren().add(done);
        }
        return Ui.panel("Customer complaints", Ui.link("All complaints", () -> go(new ComplaintsScreen())), body);
    }

    /** One complaint with the reply box and the desk's actions. */
    private Node card(Complaint c, Data d) {
        Shipment s = d.complaintParcels().get(c.id);
        Trip trip = s.tripId == null ? null : d.tripsById().get(s.tripId);
        HBox top = new HBox(8, Ui.link(c.code + " · " + c.category.label(), () -> go(new ComplaintScreen(c.id))));
        top.setAlignment(Pos.CENTER_LEFT);
        if (c.status == Complaint.Status.NEW) {
            top.getChildren().add(Ui.tag("New · " + Fmt.ago(c.createdAt), "red"));
        } else {
            top.getChildren().add(Ui.tag((c.handledBy == null ? "" : c.handledBy) + " · " + Fmt.ago(c.takenAt), "ochre"));
        }
        if (c.sentToDispatch) {
            top.getChildren().add(Ui.tag("With dispatch", "blue"));
        }
        List<Object> kv = new ArrayList<>(List.of("Parcel", s.trackingNo + " · " + s.destName.split(" — ")[0] + (trip != null ? " · " + trip.code : ""),
            "Call back", Ui.label(c.callbackPhone, "strong")));
        if (trip != null) {
            kv.addAll(List.of("Driver", trip.driver.fullName + " · " + trip.driver.phone));
        }
        if (s.customerNote != null) {
            kv.addAll(List.of("Their note", "“" + s.customerNote + "”"));
        }
        TextArea reply = new TextArea();
        reply.setPromptText("Reply to the customer (shown on their tracking page)");
        reply.setPrefRowCount(2);
        reply.setWrapText(true);
        HBox buttons = new HBox(6, Ui.btn("Reply & resolve", null, () -> Ui.act(() -> app.help.resolve(c.id, reply.getText()),
            c.code + " resolved; the customer sees your reply.", this::load), "btn-sm", "btn-primary"));
        if (c.status == Complaint.Status.NEW) {
            buttons.getChildren().add(Ui.btn("I'm on it", null, () -> Ui.act(() -> app.help.take(c.id), "The customer sees \"Being looked at\".", this::load), "btn-sm", "btn-quiet"));
        }
        if (!c.sentToDispatch) {
            buttons.getChildren().add(Ui.btn("Send to dispatch", null, () -> Ui.act(() -> app.help.sendToDispatch(c.id, null),
                c.code + " sent to dispatch.", this::load), "btn-sm", "btn-quiet"));
        }
        VBox box = new VBox(6, top, Ui.wrap("“" + c.message + "”", "ink-2"), small(Ui.facts(kv.toArray())), reply, buttons);
        box.getStyleClass().add("cmp");
        if (c.status == Complaint.Status.NEW) {
            box.getStyleClass().add("new");
        }
        return box;
    }

    private static Node small(GridPane facts) {
        facts.getChildren().forEach(n -> n.setStyle("-fx-font-size: 12px;"));
        return facts;
    }

    private Node notes(Data d) {
        VBox body = new VBox();
        if (d.notes().isEmpty()) {
            body.getChildren().add(Ui.empty("No notes", "Customers can leave the driver a note on the tracking page."));
        }
        for (Shipment s : d.notes()) {
            VBox row = new VBox(4, new HBox(8, Ui.label(s.trackingNo, "strong"),
                Ui.small(s.destName.split(" — ")[0] + (s.tripCode != null ? " · " + s.tripCode : " · not on a trip yet"))),
                Ui.wrap("“" + s.customerNote + "”", "ink-2"));
            row.getStyleClass().add("cmp");
            body.getChildren().add(row);
        }
        return Ui.panel("Notes from customers", Ui.small("Drivers see these at the stop"), body);
    }
}
