package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.service.ShipmentService;
import com.sadak.desktop.ui.MapView;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Book a shipment (dispatcher) or a parcel (warehouse desk). Click the map to set the drop point; the tracking
 * number is issued when it is saved.
 */
public class NewShipmentScreen extends Screen {

    private final Long deskWarehouseId;
    private final ComboBox<Warehouse> from = new ComboBox<>();
    private final TextField recipient = new TextField();
    private final TextField phone = new TextField();
    private final TextField destName = new TextField();
    private final TextField address = new TextField();
    private final TextField pin = new TextField();
    private final TextField weight = new TextField("120");
    private final DatePicker day = new DatePicker();
    private final TextField time = new TextField();
    private final TextField lat = new TextField();
    private final TextField lng = new TextField();
    private final Label grid = Ui.small("Click the map");
    private MapView map;

    public NewShipmentScreen(Long deskWarehouseId) {
        this.deskWarehouseId = deskWarehouseId;
    }

    @Override
    public String navKey() {
        return deskWarehouseId != null ? "desk-book" : "shipments";
    }

    @Override
    public Node build() {
        boolean desk = deskWarehouseId != null;
        map = new MapView(true, true);
        map.setMinHeight(480);
        map.setPrefHeight(480);
        map.onPick((a, b) -> {
            lat.setText(String.format(java.util.Locale.ROOT, "%.5f", a));
            lng.setText(String.format(java.util.Locale.ROOT, "%.5f", b));
            grid.setText("Square " + GridReference.of(a, b));
        });
        from.setConverter(TripsScreen.conv(w -> w == null ? "" : w.name));
        Ui.load(() -> Db.read(() -> app.warehouseDao.active()), ws -> {
            List<Warehouse> list = desk ? ws.stream().filter(w -> w.id == deskWarehouseId).toList() : ws;
            from.setItems(FXCollections.observableArrayList(list));
            if (!list.isEmpty()) {
                from.setValue(list.get(0));
            }
            map.call("warehouses", com.sadak.desktop.ui.MapData.warehouses(list));
        });
        destName.setPromptText("Moga — Sandhu Agro Traders");
        address.setPromptText("Main Bazaar, Moga, Punjab");
        pin.setPromptText("142001");
        phone.setPromptText("+91 98…");
        ZonedDateTime due = app.clock.now().atZone(Fmt.ZONE).plusHours(6).withMinute(0);
        day.setValue(due.toLocalDate());
        time.setText(due.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")));
        time.setPrefWidth(90);

        VBox body = Ui.body(
            desk ? Ui.field("Ships from", from, null) : Ui.field("Ships from", from, null),
            grid2(Ui.field("Recipient", recipient, null), Ui.field("Recipient phone", phone, null)),
            Ui.field("Drop point name", destName, null),
            Ui.field("Address", address, null),
            grid3(Ui.field("PIN code", pin, null), Ui.field("Weight (kg)", weight, null), Ui.field("Deliver by", new HBox(6, day, time), null)),
            grid2(Ui.field("Latitude", lat, null), Ui.field("Longitude", lng, null)),
            Ui.btn(desk ? "Book parcel" : "Book shipment", null, this::save, "btn-primary"));
        from.setDisable(desk);
        VBox details = Ui.panel("Details", null, body);
        VBox pick = Ui.panel("Drop point", grid, map);
        GridPane two = new GridPane();
        two.setHgap(16);
        for (int i = 0; i < 2; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(50);
            two.getColumnConstraints().add(cc);
        }
        two.addRow(0, details, pick);
        GridPane.setValignment(details, javafx.geometry.VPos.TOP);
        GridPane.setValignment(pick, javafx.geometry.VPos.TOP);
        return Ui.page(Ui.pageHead(desk ? "Desk" : "Shipments", desk ? () -> shell().open(new DeskScreen()) : this::back,
            desk ? "Book a parcel" : "Book a shipment", "Click the map to set the drop point. The tracking number is issued when you save."), two);
    }

    private static GridPane grid2(Node a, Node b) {
        GridPane g = new GridPane();
        g.setHgap(16);
        ColumnConstraints c = new ColumnConstraints();
        c.setPercentWidth(50);
        g.getColumnConstraints().addAll(c, c);
        g.addRow(0, a, b);
        return g;
    }

    private static GridPane grid3(Node a, Node b, Node c3) {
        GridPane g = new GridPane();
        g.setHgap(16);
        ColumnConstraints c = new ColumnConstraints();
        c.setPercentWidth(33.3);
        g.getColumnConstraints().addAll(c, c, c);
        g.addRow(0, a, b, c3);
        return g;
    }

    private void save() {
        Warehouse w = from.getValue();
        double la;
        double ln;
        int kg;
        Instant deadline;
        try {
            la = Double.parseDouble(lat.getText().trim());
            ln = Double.parseDouble(lng.getText().trim());
        } catch (NumberFormatException e) {
            Ui.toast("Could not book", "Click the map to set the drop point", "HIGH");
            return;
        }
        try {
            kg = Integer.parseInt(weight.getText().trim());
            deadline = day.getValue().atTime(LocalTime.parse(time.getText().trim())).atZone(Fmt.ZONE).toInstant();
        } catch (RuntimeException e) {
            Ui.toast("Could not book", "Check the weight and the delivery time (HH:mm)", "HIGH");
            return;
        }
        if (w == null) {
            return;
        }
        var req = new ShipmentService.NewShipment(w.id, recipient.getText(), phone.getText(), destName.getText(), address.getText(),
            pin.getText().trim(), la, ln, kg, deadline);
        Ui.load(() -> app.shipments.create(req), (Shipment s) -> {
            Ui.toast("Booked", s.trackingNo + " for " + s.destName, null);
            go(new ShipmentScreen(s.id));
        });
    }
}
