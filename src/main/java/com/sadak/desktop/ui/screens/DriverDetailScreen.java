package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.DriverStatus;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.List;

/** One driver: recent trips, changes, and the edit form (leave, sickness, licence renewal). */
public class DriverDetailScreen extends Screen {

    private final long driverId;
    private final StackPane holder = new StackPane();

    public DriverDetailScreen(long driverId) {
        this.driverId = driverId;
    }

    @Override
    public String navKey() {
        return "fleet";
    }

    private record Data(Driver d, List<Trip> trips, List<LogDao.Change> changes, List<Warehouse> warehouses) {
    }

    @Override
    public Node build() {
        holder.getChildren().setAll(Ui.empty(null, "Loading…"));
        load();
        return holder;
    }

    private void load() {
        Ui.load(() -> Db.read(() -> new Data(app.driverDao.get(driverId), app.tripDao.forDriver(driverId, 30),
            app.logDao.auditOf("DRIVER", driverId, 20), app.warehouseDao.active())), this::render);
    }

    private void render(Data data) {
        Driver d = data.d();
        Label back = Ui.label("← Drivers", "back-link");
        back.setOnMouseClicked(e -> back());
        boolean valid = d.licenseValidOn(Fmt.today());
        VBox headLeft = new VBox(4, back, Ui.label(d.fullName, "page-title"),
            Ui.muted(d.status.label() + " · " + d.homeWarehouseName + " · licence " + d.licenseNumber + (valid ? " valid to " : " expired ") + d.licenseExpiry));

        TableView<Trip> trips = Ui.table(t -> go(new TripScreen(t.id)));
        trips.getColumns().addAll(List.of(
            Ui.nodeCol("Trip", 90, t -> Ui.label(t.code, "code")),
            Ui.nodeCol("Status", 110, t -> Ui.tripStatus(t.status)),
            Ui.col("Planned", 110, t -> Fmt.when(t.plannedStart)),
            Ui.nodeCol("Risk", 120, t -> Ui.light(t.riskBand, t.riskScore))));
        trips.setItems(FXCollections.observableArrayList(data.trips()));
        Ui.fitRows(trips, 15);
        VBox left = new VBox(16, Ui.panel("Recent trips", null, trips), VehicleScreen.changes(data.changes()));
        HBox.setHgrow(left, Priority.ALWAYS);

        TextField name = new TextField(d.fullName);
        TextField phone = new TextField(d.phone);
        TextField lic = new TextField(d.licenseNumber);
        DatePicker exp = new DatePicker(d.licenseExpiry);
        ComboBox<Warehouse> wh = new ComboBox<>(FXCollections.observableArrayList(data.warehouses()));
        wh.setConverter(TripsScreen.conv(w -> w == null ? "" : w.name));
        data.warehouses().stream().filter(w -> w.id == d.homeWarehouseId).findFirst().ifPresent(wh::setValue);
        ComboBox<DriverStatus> st = new ComboBox<>(FXCollections.observableArrayList(DriverStatus.values()));
        st.setConverter(TripsScreen.conv(s -> s == null ? "" : s.label()));
        st.setValue(d.status);
        VBox right = new VBox(16, Ui.panel("Edit", null, Ui.body(Ui.field("Full name", name, null), Ui.field("Phone", phone, null),
            Ui.field("Licence number", lic, null), Ui.field("Licence valid to", exp, null), Ui.field("Home warehouse", wh, null),
            Ui.field("Status", st, "Drivers go on and off trips through assignment; use this for leave or sickness."),
            Ui.btn("Save", null, () -> Ui.act(() -> app.fleet.updateDriver(driverId, name.getText(), phone.getText(), lic.getText(), exp.getValue(),
                wh.getValue().id, st.getValue()), "Driver saved.", this::load)))));
        right.setMinWidth(340);
        right.setPrefWidth(340);
        right.setMaxWidth(340);
        HBox head = new HBox(16, headLeft);
        head.setAlignment(Pos.BOTTOM_LEFT);
        holder.getChildren().setAll(Ui.page(head, new HBox(16, left, right)));
    }
}
