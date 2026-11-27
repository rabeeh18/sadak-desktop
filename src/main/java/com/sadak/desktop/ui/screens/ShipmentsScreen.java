package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/** Search every shipment; book a new one. Warehouse desks see only their own. */
public class ShipmentsScreen extends Screen {

    protected final TextField q = new TextField();
    protected final ComboBox<ShipmentStatus> status = new ComboBox<>();
    protected final ComboBox<Warehouse> warehouse = new ComboBox<>();
    protected TableView<Shipment> table;
    protected final Label sub = Ui.label("", "page-sub");

    @Override
    public String navKey() {
        return "shipments";
    }

    /** Null for dispatchers (every warehouse); a warehouse id on a desk. */
    protected Long scope() {
        return null;
    }

    @Override
    public Node build() {
        table = Ui.table(s -> go(new ShipmentScreen(s.id)));
        table.getColumns().addAll(List.of(
            Ui.nodeCol("Tracking", 110, s -> Ui.label(s.trackingNo, "code")),
            Ui.nodeCol("Status", 170, s -> {
                HBox h = new HBox(4, Ui.shipmentStatus(s.status));
                if (s.wasDelayed && s.status != ShipmentStatus.FAILED) {
                    h.getChildren().add(Ui.tag("late", "orange"));
                }
                return h;
            }),
            Ui.col("Recipient", 140, s -> s.recipientName),
            Ui.col("Destination", 240, s -> s.destName),
            Ui.col("From", 60, s -> s.originCode),
            Ui.colR("Weight", 70, s -> s.weightKg + " kg"),
            Ui.col("Due", 100, s -> Fmt.when(s.deadline)),
            Ui.col("Delivered", 100, s -> Fmt.when(s.deliveredAt)),
            Ui.col("Trip", 80, s -> s.tripCode == null ? "" : s.tripCode)));
        table.setPlaceholder(Ui.empty("No shipments found", "Try a different search."));
        table.setPrefHeight(640);
        q.setPromptText("Tracking number, recipient or place");
        q.setPrefWidth(260);
        q.setOnAction(e -> reload());
        List<ShipmentStatus> statuses = new ArrayList<>();
        statuses.add(null);
        statuses.addAll(List.of(ShipmentStatus.values()));
        status.getItems().setAll(statuses);
        status.setConverter(TripsScreen.conv(s -> s == null ? "Any" : s.label()));
        warehouse.setConverter(TripsScreen.conv(w -> w == null ? "All warehouses" : w.name));
        HBox filters = new HBox(12, Ui.field("Search", q, null), Ui.field("Status", status, null));
        if (scope() == null) {
            filters.getChildren().add(Ui.field("From", warehouse, null));
            Ui.load(() -> Db.read(() -> app.warehouseDao.all()), ws -> {
                List<Warehouse> all = new ArrayList<>();
                all.add(null);
                all.addAll(ws);
                warehouse.setItems(FXCollections.observableArrayList(all));
            });
        }
        filters.getChildren().add(Ui.btn("Search", "search", this::reload));
        filters.getStyleClass().add("filters");
        reload();
        return Ui.page(head(), Ui.panel(null, null, new VBox(filters, table)));
    }

    protected Node head() {
        return headWith("Shipments",
            Ui.btn("Plan waiting shipments", null, () -> shell().open(new PlanningScreen())),
            Ui.btn("Book a shipment", "plus", () -> go(new NewShipmentScreen(null)), "btn-primary"));
    }

    protected Node headWith(String title, Node... actions) {
        HBox acts = new HBox(8, actions);
        acts.setAlignment(javafx.geometry.Pos.BOTTOM_RIGHT);
        HBox h = new HBox(16, new VBox(4, Ui.label(title, "page-title"), sub), Ui.grow(), acts);
        h.setAlignment(javafx.geometry.Pos.BOTTOM_LEFT);
        return h;
    }

    protected void reload() {
        String text = q.getText();
        ShipmentStatus st = status.getValue();
        Long wh = scope() != null ? scope() : warehouse.getValue() == null ? null : warehouse.getValue().id;
        Ui.load(() -> Db.read(() -> new Object[] {app.shipmentDao.search(text, st, wh, 300),
            app.shipmentDao.byStatus(ShipmentStatus.CREATED).stream().filter(s -> wh == null || s.originWarehouseId == wh).count()}), d -> {
            @SuppressWarnings("unchecked") List<Shipment> list = (List<Shipment>) d[0];
            table.setItems(FXCollections.observableArrayList(list));
            subtitle((long) d[1]);
        });
    }

    protected void subtitle(long waiting) {
        Node head = sub;
        ((Label) head).setText(waiting + " waiting for planning.");
    }
}
