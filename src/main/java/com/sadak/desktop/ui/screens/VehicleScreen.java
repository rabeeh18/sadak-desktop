package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.GridReference;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.MaintenanceRecord;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.VehicleStatus;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** One vehicle: figures, recent trips, the workshop log, and taking it off or back on the road. */
public class VehicleScreen extends Screen {

    private final long vehicleId;
    private final StackPane holder = new StackPane();

    public VehicleScreen(long vehicleId) {
        this.vehicleId = vehicleId;
    }

    @Override
    public String navKey() {
        return "fleet";
    }

    private record Data(Vehicle v, List<Trip> trips, List<MaintenanceRecord> records, Optional<Trip> live,
                        List<LogDao.Change> changes, List<Warehouse> warehouses) {
    }

    @Override
    public Node build() {
        holder.getChildren().setAll(Ui.empty(null, "Loading…"));
        load();
        return holder;
    }

    private void load() {
        Ui.load(() -> Db.read(() -> new Data(app.vehicleDao.get(vehicleId), app.tripDao.forVehicle(vehicleId, 60),
            app.maintenanceDao.forVehicle(vehicleId), app.tripDao.liveForVehicle(vehicleId),
            app.logDao.auditOf("VEHICLE", vehicleId, 20), app.warehouseDao.active())), this::render);
    }

    private void render(Data d) {
        Vehicle v = d.v();
        Instant now = app.clock.now();
        Label back = Ui.label("← Fleet", "back-link");
        back.setOnMouseClicked(e -> back());
        HBox title = new HBox(10, Ui.plate(v.registration), Ui.vehicleStatus(v.status));
        ((Label) title.getChildren().get(0)).setStyle("-fx-font-size: 20px;");
        title.setAlignment(Pos.CENTER_LEFT);
        HBox actions = new HBox(8);
        d.live().ifPresent(t -> actions.getChildren().add(Ui.btn("On " + t.code, "route", () -> go(new TripScreen(t.id)))));
        if (VehicleStatus.OFF_ROAD.contains(v.status) && v.status != VehicleStatus.RETIRED) {
            actions.getChildren().add(Ui.btn("Return to service", null, () -> Ui.act(() -> app.fleet.returnToService(vehicleId),
                v.registration + " is available again.", this::load), "btn-primary"));
        }
        HBox head = new HBox(16, new VBox(4, back, title, Ui.muted(v.type + " · " + v.capacityKg + " kg · based at " + v.homeWarehouseName)),
            Ui.grow(), actions);
        head.setAlignment(Pos.BOTTOM_LEFT);

        Instant monthAgo = now.minus(Duration.ofDays(30));
        long downMin = d.records().stream().mapToLong(r -> {
            Instant a = r.startedAt.isBefore(monthAgo) ? monthAgo : r.startedAt;
            Instant b = r.endedAt == null ? now : r.endedAt;
            return b.isAfter(a) ? Duration.between(a, b).toMinutes() : 0;
        }).sum();
        List<Node> cells = new ArrayList<>();
        cells.add(Ui.legendCell(Ui.legendFigure(String.valueOf(d.trips().size())), "Trips, last 60 days", null));
        cells.add(Ui.legendCell(Ui.legendFigure(Fmt.duration(Duration.ofMinutes(downMin))), "Downtime, last 30 days", null));
        cells.add(Ui.legendCell(Ui.legendFigure(GridReference.of(v.lastPosition())), "Last known square", Ui.legendNote(Fmt.ago(v.lastSeenAt))));
        cells.add(Ui.legendCell(Ui.legendFigure(String.valueOf(d.records().size())), "Workshop visits", null));

        TableView<Trip> trips = Ui.table(t -> go(new TripScreen(t.id)));
        trips.getColumns().addAll(List.of(
            Ui.nodeCol("Trip", 90, t -> Ui.label(t.code, "code")),
            Ui.nodeCol("Status", 110, t -> Ui.tripStatus(t.status)),
            Ui.col("Planned", 110, t -> Fmt.when(t.plannedStart)),
            Ui.nodeCol("Risk", 120, t -> Ui.light(t.riskBand, t.riskScore))));
        trips.setItems(FXCollections.observableArrayList(d.trips().stream().limit(15).toList()));
        Ui.fitRows(trips, 15);
        TableView<MaintenanceRecord> log = Ui.table(null);
        log.getColumns().addAll(List.of(
            Ui.col("Kind", 100, r -> Fmt.humanize(r.kind.name())),
            Ui.col("Reason", 220, r -> r.reason),
            Ui.col("From", 110, r -> Fmt.dateTime(r.startedAt)),
            Ui.col("To", 110, r -> r.endedAt != null ? Fmt.dateTime(r.endedAt) : "open"),
            Ui.col("Duration", 90, r -> r.endedAt != null ? Fmt.between(r.startedAt, r.endedAt) : "—")));
        log.setItems(FXCollections.observableArrayList(d.records()));
        log.setPlaceholder(Ui.muted("No workshop visits recorded."));
        Ui.fitRows(log, 10);
        VBox left = new VBox(16, Ui.panel("Recent trips", null, trips), Ui.panel("Workshop log", null, log), changes(d.changes()));
        HBox.setHgrow(left, Priority.ALWAYS);

        VBox right = new VBox(16);
        if (v.status == VehicleStatus.AVAILABLE) {
            ComboBox<MaintenanceRecord.Kind> kind = new ComboBox<>(FXCollections.observableArrayList(MaintenanceRecord.Kind.SCHEDULED, MaintenanceRecord.Kind.BREAKDOWN));
            kind.setConverter(TripsScreen.conv(k -> k == null ? "" : k == MaintenanceRecord.Kind.SCHEDULED ? "Scheduled service" : "Breakdown"));
            kind.setValue(MaintenanceRecord.Kind.SCHEDULED);
            TextField reason = new TextField();
            reason.setPromptText("e.g. 20,000 km service");
            right.getChildren().add(Ui.panel("Take off the road", null, Ui.body(Ui.field("Why", kind, null), Ui.field("Details", reason, null),
                Ui.btn("Mark unavailable", null, () -> Ui.act(() -> app.fleet.sendToWorkshop(vehicleId, kind.getValue(), reason.getText()),
                    v.registration + " is off the road.", this::load), "btn-danger"))));
        }
        TextField type = new TextField(v.type);
        TextField cap = new TextField(String.valueOf(v.capacityKg));
        ComboBox<Warehouse> wh = new ComboBox<>(FXCollections.observableArrayList(d.warehouses()));
        wh.setConverter(TripsScreen.conv(w -> w == null ? "" : w.name));
        d.warehouses().stream().filter(w -> w.id == v.homeWarehouseId).findFirst().ifPresent(wh::setValue);
        CheckBox sim = new CheckBox("Position comes from the simulator");
        sim.setSelected(v.simulated);
        right.getChildren().add(Ui.panel("Edit", null, Ui.body(Ui.field("Type", type, null), Ui.field("Capacity (kg)", cap, null),
            Ui.field("Home warehouse", wh, null), sim,
            Ui.btn("Save", null, () -> Ui.act(() -> app.fleet.updateVehicle(vehicleId, type.getText(), Integer.parseInt(cap.getText().trim()),
                wh.getValue().id, sim.isSelected()), "Vehicle saved.", this::load)))));
        right.setMinWidth(340);
        right.setPrefWidth(340);
        right.setMaxWidth(340);
        holder.getChildren().setAll(Ui.page(head, Ui.legendStrip(cells), new HBox(16, left, right)));
    }

    static Node changes(List<LogDao.Change> changes) {
        VBox body = Ui.body();
        if (changes.isEmpty()) {
            body.getChildren().add(Ui.small("No recorded changes."));
        }
        for (LogDao.Change c : changes) {
            HBox row = new HBox(12, Ui.label(Fmt.when(c.at()), "small"), Ui.wrap(c.summary(), "small"), Ui.grow(), Ui.small(c.actor()));
            row.setAlignment(Pos.TOP_LEFT);
            body.getChildren().add(row);
        }
        return Ui.panel("Changes", null, body);
    }
}
