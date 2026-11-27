package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.MaintenanceRecord;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.VehicleStatus;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.ui.Dialogs;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Fleet: vehicles, drivers, warehouses and the workshop log, as four tabs. */
public class FleetScreen extends Screen {

    private final String tab;
    private final StackPane holder = new StackPane();
    private final Label title = Ui.label("", "page-sub");

    public FleetScreen() {
        this("vehicles");
    }

    public FleetScreen(String tab) {
        this.tab = tab;
    }

    @Override
    public String navKey() {
        return "fleet";
    }

    @Override
    public Node build() {
        HBox tabs = new HBox();
        tabs.getStyleClass().add("tabs");
        for (String[] t : new String[][] {{"vehicles", "Vehicles"}, {"drivers", "Drivers"}, {"warehouses", "Warehouses"}, {"maintenance", "Workshop log"}}) {
            Button b = new Button(t[1]);
            b.getStyleClass().setAll("tab-btn");
            if (t[0].equals(tab)) {
                b.getStyleClass().add("selected");
            }
            b.setOnAction(e -> shell().open(new FleetScreen(t[0])));
            tabs.getChildren().add(b);
        }
        holder.getChildren().setAll(Ui.empty(null, "Loading…"));
        switch (tab) {
            case "drivers" -> drivers();
            case "warehouses" -> warehouses();
            case "maintenance" -> maintenance();
            default -> vehicles();
        }
        VBox head = new VBox(4, Ui.label("Fleet", "page-title"), title);
        return Ui.page(head, tabs, holder);
    }

    private void refresh() {
        shell().open(new FleetScreen(tab));
    }

    private ComboBox<Warehouse> warehousePicker(List<Warehouse> ws) {
        ComboBox<Warehouse> c = new ComboBox<>(FXCollections.observableArrayList(ws));
        c.setConverter(TripsScreen.conv(w -> w == null ? "" : w.name));
        if (!ws.isEmpty()) {
            c.setValue(ws.get(0));
        }
        return c;
    }

    // ---------------------------------------------------------------- vehicles

    private void vehicles() {
        Ui.load(() -> Db.read(() -> new Object[] {app.vehicleDao.all(), app.warehouseDao.active()}), d -> {
            @SuppressWarnings("unchecked") List<Vehicle> vs = (List<Vehicle>) d[0];
            @SuppressWarnings("unchecked") List<Warehouse> ws = (List<Warehouse>) d[1];
            Map<VehicleStatus, Long> counts = vs.stream().collect(Collectors.groupingBy(v -> v.status, Collectors.counting()));
            title.setText(vs.size() + " vehicles · " + counts.getOrDefault(VehicleStatus.AVAILABLE, 0L) + " available · "
                + counts.getOrDefault(VehicleStatus.ON_TRIP, 0L) + " on trips · "
                + (counts.getOrDefault(VehicleStatus.BROKEN_DOWN, 0L) + counts.getOrDefault(VehicleStatus.MAINTENANCE, 0L)) + " off the road");
            TableView<Vehicle> t = Ui.table(v -> go(new VehicleScreen(v.id)));
            t.getColumns().addAll(List.of(
                Ui.nodeCol("Registration", 130, v -> Ui.plate(v.registration)),
                Ui.col("Type", 180, v -> v.type),
                Ui.colR("Capacity", 80, v -> v.capacityKg + " kg"),
                Ui.col("Base", 120, v -> v.homeWarehouseName),
                Ui.nodeCol("Status", 110, v -> Ui.vehicleStatus(v.status)),
                Ui.col("Last seen", 100, v -> Fmt.ago(v.lastSeenAt)),
                Ui.nodeCol("Sq.", 44, v -> Ui.gridRef(GridReference.of(v.lastPosition()))),
                Ui.col("Feed", 80, v -> v.simulated ? "Simulated" : "Live GPS")));
            t.setItems(FXCollections.observableArrayList(vs));
            t.setPrefHeight(620);
            TextField reg = new TextField();
            reg.setPromptText("PB 10 GX 4471");
            TextField type = new TextField();
            type.setPromptText("Tata 407 light truck");
            TextField cap = new TextField("2500");
            ComboBox<Warehouse> wh = warehousePicker(ws);
            VBox add = Ui.body(Ui.field("Registration", reg, null), Ui.field("Type", type, null), Ui.field("Capacity (kg)", cap, null),
                Ui.field("Home warehouse", wh, null), Ui.btn("Register", null, () -> Ui.act(() -> app.fleet.createVehicle(reg.getText(), type.getText(),
                    parse(cap.getText()), wh.getValue().id), "Vehicle registered.", this::refresh), "btn-primary"));
            holder.getChildren().setAll(side(Ui.panel(null, null, t), Ui.panel("Register a vehicle", null, add)));
        });
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static Node side(Node main, Node aside) {
        HBox.setHgrow(main, Priority.ALWAYS);
        VBox a = new VBox(16, aside);
        a.setMinWidth(340);
        a.setPrefWidth(340);
        a.setMaxWidth(340);
        return new HBox(16, main, a);
    }

    // ---------------------------------------------------------------- drivers

    private void drivers() {
        Ui.load(() -> Db.read(() -> new Object[] {app.driverDao.all(), app.warehouseDao.active(),
            Sql.list("SELECT d.id, u.username FROM drivers d JOIN users u ON u.id = d.user_id", rs -> Map.entry(rs.getLong(1), rs.getString(2)))}), d -> {
            @SuppressWarnings("unchecked") List<Driver> ds = (List<Driver>) d[0];
            @SuppressWarnings("unchecked") List<Warehouse> ws = (List<Warehouse>) d[1];
            @SuppressWarnings("unchecked") Map<Long, String> logins = ((List<Map.Entry<Long, String>>) d[2]).stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            title.setText(ds.size() + " drivers");
            TableView<Driver> t = Ui.table(x -> go(new DriverDetailScreen(x.id)));
            t.getColumns().addAll(List.of(
                Ui.nodeCol("Driver", 170, x -> Ui.label(x.fullName, "strong")),
                Ui.col("Phone", 130, x -> x.phone),
                Ui.col("Base", 70, x -> x.homeCity),
                Ui.col("Status", 100, x -> x.status.label()),
                Ui.col("Licence", 160, x -> x.licenseNumber),
                Ui.nodeCol("Valid to", 130, x -> {
                    if (!x.licenseValidOn(Fmt.today())) {
                        return Ui.tag("Expired " + Fmt.shortDay(x.licenseExpiry), "red");
                    }
                    if (x.licenseExpiry.isBefore(Fmt.today().plusDays(30))) {
                        return Ui.tag("Expires " + Fmt.shortDay(x.licenseExpiry), "ochre");
                    }
                    return Ui.label(x.licenseExpiry.toString());
                }),
                Ui.col("App login", 110, x -> logins.getOrDefault(x.id, "—"))));
            t.setItems(FXCollections.observableArrayList(ds));
            t.setPrefHeight(620);
            // This form is defined in FXML (ui/fxml/AddDriver.fxml) with AddDriverController.
            Node add = com.sadak.desktop.ui.fxml.AddDriverController.load(app, ws, driver -> refresh());
            holder.getChildren().setAll(side(Ui.panel(null, null, t), Ui.panel("Add a driver", null, add)));
        });
    }

    // ---------------------------------------------------------------- warehouses

    private void warehouses() {
        Ui.load(() -> Db.read(() -> new Object[] {app.warehouseDao.all(), app.vehicleDao.all()}), d -> {
            @SuppressWarnings("unchecked") List<Warehouse> ws = (List<Warehouse>) d[0];
            @SuppressWarnings("unchecked") List<Vehicle> vs = (List<Vehicle>) d[1];
            Map<Long, Long> counts = vs.stream().collect(Collectors.groupingBy(v -> v.homeWarehouseId, Collectors.counting()));
            title.setText(ws.size() + " warehouses");
            TableView<Warehouse> t = Ui.table(null);
            t.getColumns().addAll(List.of(
                Ui.nodeCol("Code", 60, w -> Ui.gridRef(w.code)),
                Ui.nodeCol("Warehouse", 170, w -> Ui.two(w.name, w.city, "strong")),
                Ui.col("Address", 230, w -> w.address),
                Ui.nodeCol("Desk", 160, w -> w.deskPhone == null ? Ui.muted("Not set") : Ui.two(w.deskPhone, w.deskOpens + "–" + w.deskCloses)),
                Ui.nodeCol("Sq.", 44, w -> Ui.gridRef(GridReference.of(w.lat, w.lng))),
                Ui.colR("Vehicles", 70, w -> String.valueOf(counts.getOrDefault(w.id, 0L))),
                Ui.nodeCol("Status", 80, w -> Ui.tag(w.active ? "Active" : "Inactive", w.active ? "green" : "ink")),
                Ui.nodeCol("", 70, w -> Ui.btn("Edit", null, () -> editWarehouse(w), "btn-sm", "btn-quiet"))));
            t.setItems(FXCollections.observableArrayList(ws));
            Ui.fitRows(t, 20);
            TextField code = new TextField();
            code.setPromptText("SGR");
            TextField name = new TextField();
            TextField city = new TextField();
            TextField addr = new TextField();
            TextField lat = new TextField();
            TextField lng = new TextField();
            VBox add = Ui.body(Ui.field("Code", code, null), Ui.field("Name", name, null), Ui.field("City", city, null), Ui.field("Address", addr, null),
                new HBox(8, Ui.field("Latitude", lat, null), Ui.field("Longitude", lng, null)),
                Ui.btn("Add warehouse", null, () -> Ui.act(() -> app.fleet.createWarehouse(code.getText(), name.getText(), city.getText(), addr.getText(),
                    num(lat.getText()), num(lng.getText())), "Warehouse added.", this::refresh), "btn-primary"));
            holder.getChildren().setAll(side(Ui.panel(null, null, t), Ui.panel("Add a warehouse", null, add)));
        });
    }

    private static double num(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void editWarehouse(Warehouse w) {
        TextField name = new TextField(w.name);
        TextField city = new TextField(w.city);
        TextField addr = new TextField(w.address);
        TextField lat = new TextField(String.valueOf(w.lat));
        TextField lng = new TextField(String.valueOf(w.lng));
        TextField phone = new TextField(w.deskPhone == null ? "" : w.deskPhone);
        TextField opens = new TextField(w.deskOpens == null ? "09:00" : w.deskOpens.toString());
        TextField closes = new TextField(w.deskCloses == null ? "19:00" : w.deskCloses.toString());
        CheckBox active = new CheckBox("Active");
        active.setSelected(w.active);
        if (Dialogs.form("Edit " + w.name, "Save", Ui.field("Name", name, null), Ui.field("City", city, null), Ui.field("Address", addr, null),
                new HBox(8, Ui.field("Lat", lat, null), Ui.field("Lng", lng, null)),
                Ui.field("Desk phone (shown to customers)", phone, null), new HBox(8, Ui.field("Desk opens", opens, null), Ui.field("Desk closes", closes, null)),
                active)) {
            Ui.act(() -> {
                app.fleet.updateWarehouse(w.id, name.getText(), city.getText(), addr.getText(), num(lat.getText()), num(lng.getText()), active.isSelected());
                app.fleet.updateWarehouseDesk(w.id, phone.getText(), time(opens.getText()), time(closes.getText()));
            }, "Warehouse saved.", this::refresh);
        }
    }

    private static LocalTime time(String s) {
        try {
            return LocalTime.parse(s.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- workshop log

    private void maintenance() {
        title.setText("Breakdowns and scheduled services. Downtime feeds the analytics.");
        Ui.load(() -> Db.read(() -> app.maintenanceDao.recent(100)), list -> {
            TableView<MaintenanceRecord> t = Ui.table(r -> go(new VehicleScreen(r.vehicleId)));
            Function<MaintenanceRecord, String> to = r -> r.endedAt != null ? Fmt.dateTime(r.endedAt) : "still in workshop";
            t.getColumns().addAll(List.of(
                Ui.nodeCol("Vehicle", 130, r -> Ui.plate(r.registration)),
                Ui.nodeCol("Kind", 110, r -> Ui.tag(Fmt.humanize(r.kind.name()), r.kind == MaintenanceRecord.Kind.BREAKDOWN ? "red" : "ink")),
                Ui.col("Reason", 260, r -> r.reason),
                Ui.col("From", 120, r -> Fmt.dateTime(r.startedAt)),
                Ui.col("To", 130, to),
                Ui.col("Duration", 100, r -> Fmt.duration(r.durationUntil(app.clock.now()))),
                Ui.col("By", 90, r -> r.createdBy == null ? "—" : r.createdBy)));
            t.setItems(FXCollections.observableArrayList(list));
            t.setPrefHeight(640);
            holder.getChildren().setAll(Ui.panel(null, null, t));
        });
    }
}
