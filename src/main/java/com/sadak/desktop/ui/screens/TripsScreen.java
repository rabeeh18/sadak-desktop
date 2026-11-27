package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.live.TripSummary;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.Trip;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** Every planned, live and finished trip, with filters. */
public class TripsScreen extends Screen {

    private final ComboBox<TripStatus> status = new ComboBox<>();
    private final ComboBox<Warehouse> warehouse = new ComboBox<>();
    private final ComboBox<Vehicle> vehicle = new ComboBox<>();
    private final ComboBox<Driver> driver = new ComboBox<>();
    private final DatePicker from = new DatePicker();
    private final DatePicker to = new DatePicker();
    private TableView<Trip> table;
    private Map<Long, Long> stopCounts = Map.of();

    @Override
    public String navKey() {
        return "trips";
    }

    @Override
    public Node build() {
        table = Ui.table(t -> go(new TripScreen(t.id)));
        table.getColumns().addAll(List.of(
            Ui.nodeCol("Trip", 90, t -> Ui.label(t.code, "code")),
            Ui.nodeCol("Status", 110, t -> Ui.tripStatus(t.status)),
            Ui.nodeCol("Risk", 120, t -> {
                TripSummary s = app.monitoring.summary(t.id);
                if (s != null) {
                    return Ui.light(s.riskBand(), s.riskScore());
                }
                return t.status == TripStatus.CANCELLED ? Ui.label("") : Ui.light(t.riskBand, t.riskScore);
            }),
            Ui.nodeCol("Vehicle", 120, t -> Ui.plate(t.vehicle.registration)),
            Ui.col("Driver", 150, t -> t.driver.fullName),
            Ui.col("Warehouse", 130, t -> t.warehouse.name),
            Ui.col("Planned start", 110, t -> Fmt.when(t.plannedStart)),
            Ui.colR("Stops", 60, t -> String.valueOf(stopCounts.getOrDefault(t.id, 0L))),
            Ui.colR("Load", 80, t -> t.totalWeightKg + " kg"),
            Ui.col("Finished", 100, t -> t.actualEnd != null ? Fmt.when(t.actualEnd) : "—")));
        table.setPlaceholder(Ui.empty("No trips match these filters", "Widen the date range or clear a filter."));

        List<TripStatus> statuses = new ArrayList<>();
        statuses.add(null);
        statuses.addAll(List.of(TripStatus.values()));
        status.getItems().setAll(statuses);
        status.setConverter(conv(s -> s == null ? "Any" : s.label()));
        status.setValue(null);
        warehouse.setConverter(conv(w -> w == null ? "All" : w.name));
        vehicle.setConverter(conv(v -> v == null ? "All" : v.registration));
        driver.setConverter(conv(d -> d == null ? "All" : d.fullName));
        from.setValue(Fmt.today().minusDays(13));
        to.setValue(Fmt.today().plusDays(1));
        Ui.load(() -> Db.read(() -> new Object[] {app.warehouseDao.all(), app.vehicleDao.all(), app.driverDao.all()}), d -> {
            fill(warehouse, (List<?>) d[0]);
            fill(vehicle, (List<?>) d[1]);
            fill(driver, (List<?>) d[2]);
        });
        HBox filters = new HBox(12,
            Ui.field("Status", status, null), Ui.field("Warehouse", warehouse, null), Ui.field("Vehicle", vehicle, null),
            Ui.field("Driver", driver, null), Ui.field("Planned from", from, null), Ui.field("to", to, null),
            Ui.btn("Apply", "filter", this::reload));
        filters.getStyleClass().add("filters");
        filters.getChildren().forEach(n -> ((javafx.scene.layout.Region) n).setMinWidth(130));
        VBox panel = Ui.panel(null, null, new VBox(filters, table));
        table.setPrefHeight(640);
        reload();
        return Ui.page(
            Ui.pageHead(null, null, "Trips", "Every planned, live and finished trip. Live trips show their current risk.",
                Ui.btn("Plan a trip", "plus", () -> shell().open(new PlanningScreen()), "btn-primary")),
            panel);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void fill(ComboBox box, List<?> items) {
        List<Object> all = new ArrayList<>();
        all.add(null);
        all.addAll(items);
        box.setItems(FXCollections.observableArrayList(all));
        box.setValue(null);
    }

    static <T> StringConverter<T> conv(Function<T, String> f) {
        return new StringConverter<>() {
            @Override
            public String toString(T t) {
                return f.apply(t);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }

    private void reload() {
        LocalDate f = from.getValue() == null ? Fmt.today().minusDays(60) : from.getValue();
        LocalDate t = to.getValue() == null ? Fmt.today().plusDays(1) : to.getValue();
        TripStatus st = status.getValue();
        Long wh = warehouse.getValue() == null ? null : warehouse.getValue().id;
        Long veh = vehicle.getValue() == null ? null : vehicle.getValue().id;
        Long drv = driver.getValue() == null ? null : driver.getValue().id;
        Ui.load(() -> Db.read(() -> {
            Instant start = f.atStartOfDay(Fmt.ZONE).toInstant();
            Instant end = t.plusDays(1).atStartOfDay(Fmt.ZONE).toInstant();
            List<Trip> list = new ArrayList<>(app.tripDao.recent(start, st, wh, 400));
            list.removeIf(x -> x.plannedStart.isAfter(end) || (veh != null && x.vehicleId != veh) || (drv != null && x.driverId != drv));
            Map<Long, Vehicle> vs = new java.util.HashMap<>();
            app.vehicleDao.all().forEach(v -> vs.put(v.id, v));
            Map<Long, Driver> ds = new java.util.HashMap<>();
            app.driverDao.all().forEach(d -> ds.put(d.id, d));
            Map<Long, Warehouse> ws = new java.util.HashMap<>();
            app.warehouseDao.all().forEach(w -> ws.put(w.id, w));
            for (Trip x : list) {
                x.vehicle = vs.get(x.vehicleId);
                x.driver = ds.get(x.driverId);
                x.warehouse = ws.get(x.warehouseId);
            }
            stopCounts = app.tripDao.stopCounts(list.stream().map(x -> x.id).toList());
            return list;
        }), list -> table.setItems(FXCollections.observableArrayList(list)));
        Objects.requireNonNull(Sql.class);
    }
}
