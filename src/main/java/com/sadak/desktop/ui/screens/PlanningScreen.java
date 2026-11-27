package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.DriverStatus;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.VehicleStatus;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.service.TripService;
import com.sadak.desktop.ui.MapView;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plan a trip: tick waiting parcels, choose a truck and driver, set the departure. */
public class PlanningScreen extends Screen {

    private final ComboBox<Warehouse> warehouse = new ComboBox<>();
    private final Set<Long> picked = new LinkedHashSet<>();
    private final Map<Long, CheckBox> boxes = new HashMap<>();
    private List<Shipment> waiting = List.of();
    private final ComboBox<Vehicle> vehicle = new ComboBox<>();
    private final ComboBox<Driver> driver = new ComboBox<>();
    private final DatePicker day = new DatePicker();
    private final TextField time = new TextField();
    private final CheckBox auto = new CheckBox("Simulated driver completes deliveries");
    private final CheckBox startNow = new CheckBox("Start immediately");
    private final Label load = Ui.label("0 kg", "strong");
    private final StackPane loadBar = new StackPane();
    private final Region loadFill = new Region();
    private final Label loadHint = Ui.label("Select shipments to see the load.", "field-hint");
    private final Label stopCount = Ui.small("0");
    private final StackPane tableHolder = new StackPane();
    private final Label tableTitle = Ui.label("Waiting", "panel-head-title");
    private MapView map;

    @Override
    public String navKey() {
        return "planning";
    }

    @Override
    public Node build() {
        map = new MapView(true, true);
        map.setMinHeight(260);
        map.setPrefHeight(260);
        warehouse.setConverter(TripsScreen.conv(w -> w == null ? "" : w.name));
        warehouse.setMinWidth(220);
        warehouse.setOnAction(e -> loadWarehouse());
        vehicle.setConverter(TripsScreen.conv(v -> v == null ? "" : v.registration + " · " + v.capacityKg + " kg · " + v.homeWarehouseCode));
        vehicle.setOnAction(e -> updateLoad());
        driver.setConverter(TripsScreen.conv(d -> d == null ? "" : d.fullName + " · " + d.homeCity
            + (d.licenseValidOn(Fmt.today()) ? "" : " · licence expired")));
        driver.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(Driver d, boolean empty) {
                super.updateItem(d, empty);
                setText(empty || d == null ? null : driver.getConverter().toString(d));
                setDisable(d != null && !d.licenseValidOn(Fmt.today()));
                setStyle(d != null && !d.licenseValidOn(Fmt.today()) ? "-fx-text-fill: #66624f;" : "");
            }
        });
        auto.setSelected(true);
        ZonedDateTime start = app.clock.now().atZone(Fmt.ZONE).plusMinutes(15);
        day.setValue(start.toLocalDate());
        time.setText(start.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")));
        time.setPrefWidth(90);
        loadBar.getStyleClass().add("progress-track");
        loadBar.setStyle("-fx-min-height: 8px; -fx-pref-height: 8px; -fx-max-height: 8px;");
        loadFill.getStyleClass().add("progress-fill");
        loadFill.setStyle("-fx-min-height: 8px; -fx-pref-height: 8px; -fx-max-height: 8px;");
        loadBar.setAlignment(Pos.CENTER_LEFT);
        loadBar.getChildren().setAll(loadFill);
        loadFill.setMaxWidth(0);

        CheckBox all = new CheckBox("Select all");
        // Select all works on the data, not on the rows that happen to be drawn.
        all.setOnAction(e -> {
            picked.clear();
            if (all.isSelected()) {
                waiting.forEach(s -> picked.add(s.id));
            }
            boxes.values().forEach(b -> b.setSelected(all.isSelected()));
            if (tableHolder.getChildren().get(0) instanceof TableView<?> t) {
                t.refresh();
            }
            updateLoad();
        });
        VBox left = Ui.panel(null, null, null);
        HBox head = new HBox(12, tableTitle, Ui.grow(), all);
        head.getStyleClass().add("panel-head");
        head.setAlignment(Pos.CENTER_LEFT);
        left.getChildren().addAll(head, tableHolder);
        HBox.setHgrow(left, Priority.ALWAYS);

        Button plan = Ui.btn("Plan trip", null, this::plan, "btn-primary");
        plan.setMaxWidth(Double.MAX_VALUE);
        VBox loadBox = new VBox(4, new HBox(Ui.label("Load"), Ui.grow(), load), loadBar, loadHint);
        HBox when = new HBox(8, day, time);
        VBox tripBody = Ui.body(Ui.field("Vehicle", vehicle, null), loadBox, Ui.field("Driver", driver, null),
            Ui.field("Departs", when, "Simulated trips depart automatically at this time."), auto, startNow, plan,
            Ui.wrap("Capacity, driver licence and availability are checked again when you submit.", "field-hint"));
        VBox right = new VBox(16, Ui.panel("Trip", null, tripBody), Ui.panel("Selected stops", stopCount, map));
        right.setMinWidth(380);
        right.setPrefWidth(380);
        right.setMaxWidth(380);

        // Open on the warehouse with the most parcels waiting, as a dispatcher would.
        Ui.load(() -> Db.read(() -> new Object[] {app.warehouseDao.active(), app.shipmentDao.byStatus(com.sadak.desktop.model.ShipmentStatus.CREATED)}), d -> {
            @SuppressWarnings("unchecked") List<Warehouse> ws = (List<Warehouse>) d[0];
            @SuppressWarnings("unchecked") List<Shipment> created = (List<Shipment>) d[1];
            warehouse.setItems(FXCollections.observableArrayList(ws));
            ws.stream().max(java.util.Comparator.comparingLong(w -> created.stream().filter(s -> s.originWarehouseId == w.id).count()))
                .ifPresent(warehouse::setValue);
        });
        return Ui.page(
            Ui.pageHead(null, null, "Plan a trip",
                "Pick waiting shipments, a vehicle and a driver. Stops are grouped by address and ordered nearest-first; the road route is fetched once and stored.",
                warehouse),
            new HBox(16, left, right));
    }

    private void loadWarehouse() {
        Warehouse w = warehouse.getValue();
        if (w == null) {
            return;
        }
        tableTitle.setText("Waiting at " + w.name);
        picked.clear();
        boxes.clear();
        Ui.load(() -> Db.read(() -> new Object[] {app.shipmentDao.unplanned(w.id), app.vehicleDao.byStatus(VehicleStatus.AVAILABLE),
            app.driverDao.byStatus(DriverStatus.AVAILABLE)}), d -> {
            @SuppressWarnings("unchecked") List<Shipment> ships = (List<Shipment>) d[0];
            @SuppressWarnings("unchecked") List<Vehicle> vs = new ArrayList<>((List<Vehicle>) d[1]);
            @SuppressWarnings("unchecked") List<Driver> ds = new ArrayList<>((List<Driver>) d[2]);
            vs.sort((a, b) -> Boolean.compare(a.homeWarehouseId != w.id, b.homeWarehouseId != w.id));
            ds.sort((a, b) -> Boolean.compare(a.homeWarehouseId != w.id, b.homeWarehouseId != w.id));
            waiting = ships;
            vehicle.setItems(FXCollections.observableArrayList(vs));
            driver.setItems(FXCollections.observableArrayList(ds));
            if (!vs.isEmpty()) {
                vehicle.setValue(vs.get(0));
            }
            ds.stream().filter(x -> x.licenseValidOn(Fmt.today())).findFirst().ifPresent(driver::setValue);
            renderTable(w);
            updateLoad();
        });
    }

    private void renderTable(Warehouse w) {
        if (waiting.isEmpty()) {
            VBox empty = Ui.empty("Nothing waiting here", "Book a shipment or choose another warehouse.");
            empty.getChildren().add(Ui.btn("Book a shipment", null, () -> go(new NewShipmentScreen(null)), "btn-sm"));
            tableHolder.getChildren().setAll(empty);
            return;
        }
        TableView<Shipment> t = Ui.table(null);
        t.getColumns().addAll(List.of(
            Ui.nodeCol("", 40, s -> {
                CheckBox b = new CheckBox();
                b.setSelected(picked.contains(s.id));
                b.selectedProperty().addListener((o, a, on) -> {
                    if (on) {
                        picked.add(s.id);
                    } else {
                        picked.remove(s.id);
                    }
                    updateLoad();
                });
                boxes.put(s.id, b);
                return b;
            }),
            Ui.nodeCol("Shipment", 140, s -> Ui.two(s.trackingNo, s.recipientName, "strong")),
            Ui.col("Destination", 240, s -> s.destName),
            Ui.nodeCol("Sq.", 44, s -> Ui.gridRef(GridReference.of(s.destLat, s.destLng))),
            Ui.colR("Weight", 70, s -> s.weightKg + " kg"),
            Ui.col("Due", 90, s -> Fmt.when(s.deadline))));
        t.setItems(FXCollections.observableArrayList(waiting));
        t.setPrefHeight(620);
        tableHolder.getChildren().setAll(t);
    }

    private void updateLoad() {
        int kg = waiting.stream().filter(s -> picked.contains(s.id)).mapToInt(s -> s.weightKg).sum();
        Vehicle v = vehicle.getValue();
        load.setText(kg + " kg" + (v != null ? " of " + v.capacityKg : ""));
        double share = v == null || v.capacityKg == 0 ? 0 : Math.min(1, kg / (double) v.capacityKg);
        loadFill.maxWidthProperty().bind(loadBar.widthProperty().multiply(share));
        boolean over = v != null && kg > v.capacityKg;
        loadFill.setStyle(loadFill.getStyle().replaceAll("-fx-background-color:[^;]*;", "") + (over ? "-fx-background-color: -road;" : ""));
        loadHint.setText(picked.isEmpty() ? "Select shipments to see the load." : over ? "Over capacity: choose a bigger vehicle or fewer shipments."
            : Math.round(share * 100) + "% of capacity");
        loadHint.getStyleClass().remove("text-road");
        if (over) {
            loadHint.getStyleClass().add("text-road");
        }
        List<Shipment> chosen = waiting.stream().filter(s -> picked.contains(s.id)).toList();
        Set<String> stops = new LinkedHashSet<>();
        chosen.forEach(s -> stops.add(String.format(java.util.Locale.ROOT, "%.4f,%.4f", s.destLat, s.destLng)));
        stopCount.setText(String.valueOf(stops.size()));
        Warehouse w = warehouse.getValue();
        List<Map<String, Object>> items = new ArrayList<>();
        int seq = 1;
        for (Shipment s : waiting) {
            Map<String, Object> m = new HashMap<>();
            m.put("lat", s.destLat);
            m.put("lng", s.destLng);
            m.put("name", s.trackingNo + " · " + s.destName);
            if (picked.contains(s.id)) {
                m.put("seq", seq++);
            }
            items.add(m);
        }
        Map<String, Object> p = new HashMap<>();
        p.put("items", items);
        p.put("fit", true);
        if (w != null) {
            p.put("warehouse", Map.of("lat", w.lat, "lng", w.lng, "code", w.code));
        }
        map.call("points", p);
    }

    private void plan() {
        Warehouse w = warehouse.getValue();
        Vehicle v = vehicle.getValue();
        Driver d = driver.getValue();
        if (w == null || v == null || d == null) {
            Ui.toast("Could not plan", "Choose a vehicle and a driver", "HIGH");
            return;
        }
        Instant start;
        try {
            LocalTime t = LocalTime.parse(time.getText().trim());
            LocalDate date = day.getValue() == null ? Fmt.today() : day.getValue();
            start = date.atTime(t).atZone(Fmt.ZONE).toInstant();
        } catch (RuntimeException e) {
            Ui.toast("Could not plan", "Enter the departure time as HH:mm, for example 14:30", "HIGH");
            return;
        }
        List<Long> ids = new ArrayList<>(picked);
        boolean now = startNow.isSelected();
        boolean simulated = auto.isSelected();
        Instant departs = now ? app.clock.now() : start;
        Ui.load(() -> {
            Trip trip = app.trips.plan(new TripService.PlanRequest(w.id, ids, v.id, d.id, departs, simulated));
            if (now) {
                app.trips.start(trip.id);
            }
            return trip;
        }, trip -> {
            Ui.toast("Trip planned", trip.code + " with " + trip.stops.size() + " stops" + (now ? ", on the road now" : ""), null);
            go(new TripScreen(trip.id));
        });
    }
}
