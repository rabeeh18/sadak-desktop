package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.dao.ReportDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.db.Sql;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.Vehicle;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.StackedBarChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/** The trip history in figures and charts, filtered by dates, warehouse, vehicle and driver; CSV export. */
public class AnalyticsScreen extends Screen {

    private final DatePicker from = new DatePicker();
    private final DatePicker to = new DatePicker();
    private final ComboBox<Warehouse> warehouse = new ComboBox<>();
    private final ComboBox<Vehicle> vehicle = new ComboBox<>();
    private final ComboBox<Driver> driver = new ComboBox<>();
    private final StackPane holder = new StackPane();
    private final Label range = Ui.label("", "page-sub");

    @Override
    public String navKey() {
        return "analytics";
    }

    @Override
    public Node build() {
        from.setValue(Fmt.today().minusDays(27));
        to.setValue(Fmt.today());
        warehouse.setConverter(TripsScreen.conv(w -> w == null ? "All" : w.name));
        vehicle.setConverter(TripsScreen.conv(v -> v == null ? "All" : v.registration));
        driver.setConverter(TripsScreen.conv(d -> d == null ? "All" : d.fullName));
        Ui.load(() -> Db.read(() -> new Object[] {app.warehouseDao.all(), app.vehicleDao.all(), app.driverDao.all()}), d -> {
            fill(warehouse, (List<?>) d[0]);
            fill(vehicle, (List<?>) d[1]);
            fill(driver, (List<?>) d[2]);
        });
        HBox filters = new HBox(12, Ui.field("From", from, null), Ui.field("To", to, null), Ui.field("Warehouse", warehouse, null),
            Ui.field("Vehicle", vehicle, null), Ui.field("Driver", driver, null), Ui.btn("Apply", null, this::load));
        filters.getStyleClass().add("filters");
        filters.setStyle("-fx-border-width: 0;");
        HBox acts = new HBox(8, Ui.btn("Export trips (CSV)", "download", this::export));
        HBox head = new HBox(16, new VBox(4, Ui.label("Analytics", "page-title"), range), Ui.grow(), acts);
        head.setAlignment(javafx.geometry.Pos.BOTTOM_LEFT);
        holder.getChildren().setAll(Ui.empty(null, "Loading…"));
        load();
        return Ui.page(head, Ui.panel(null, null, filters), holder);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void fill(ComboBox box, List<?> items) {
        List<Object> all = new ArrayList<>();
        all.add(null);
        all.addAll(items);
        box.setItems(FXCollections.observableArrayList(all));
        box.setValue(null);
    }

    private ReportDao.Filter filter() {
        LocalDate f = from.getValue() == null ? Fmt.today().minusDays(27) : from.getValue();
        LocalDate t = to.getValue() == null ? Fmt.today() : to.getValue();
        return new ReportDao.Filter(f, t, warehouse.getValue() == null ? null : warehouse.getValue().id,
            vehicle.getValue() == null ? null : vehicle.getValue().id, driver.getValue() == null ? null : driver.getValue().id);
    }

    private record Data(Map<String, Object> s, List<Map<String, Object>> daily, List<Map<String, Object>> towns,
                        List<Map<String, Object>> warehouses, List<Map<String, Object>> drivers, List<Map<String, Object>> failures,
                        List<Map<String, Object>> incidents) {
    }

    private void load() {
        ReportDao.Filter f = filter();
        Ui.load(() -> Db.read(() -> new Data(app.reports.summary(f, app.clock.now()), app.reports.daily(f), app.reports.byTown(f),
            app.reports.byWarehouse(f), app.reports.byDriver(f), app.reports.failureReasons(f), app.reports.incidentsDaily(f))), d -> render(f, d));
    }

    private static String one(Object v) {
        return v == null ? "—" : Fmt.one(Sql.num(v));
    }

    private static long n(Object v) {
        return (long) Sql.num(v);
    }

    private void render(ReportDao.Filter f, Data d) {
        Map<String, Object> s = d.s();
        range.setText(Fmt.day(f.from()) + " to " + Fmt.day(f.to()) + " · " + n(s.get("trips")) + " trips · demo history is synthetic");
        List<Node> row1 = List.of(
            cell(s.get("on_time_rate") == null ? "—" : one(s.get("on_time_rate")) + "%", null, "On-time delivery rate", "delivered by deadline ÷ (delivered + failed)", null),
            cell(one(s.get("avg_late_min")), "min", "Average delivery delay", "mean lateness of late deliveries only", null),
            cell(String.valueOf(n(s.get("breaches"))), null, "SLA breaches", "late, failed, or deadline passed en route", n(s.get("breaches")) > 0 ? "warn" : null),
            cell(s.get("utilisation") == null ? "—" : one(s.get("utilisation")) + "%", null, "Fleet utilisation",
                "hours on trips ÷ (" + s.get("vehicles") + " vehicles × " + s.get("days") + " days × 12 h)", null));
        List<Node> row2 = List.of(
            cell(one(s.get("downtime_hours")), "h", "Vehicle downtime", "breakdowns and workshop time in range", null),
            cell(one(s.get("resolve_min")), "min", "Incident resolution time", "mean, " + n(s.get("incidents")) + " incidents", null),
            cell(Fmt.ratioDelta(Sql.numOrNull(s.get("efficiency"))), null, "Route efficiency", "actual vs planned trip duration", null),
            cell(s.get("stop_completion") == null ? "—" : one(s.get("stop_completion")) + "%", null, "Stop completion rate", "completed ÷ closed delivery stops", null));
        GridPane strip2 = Ui.legendStrip(row2);
        strip2.setStyle("-fx-border-width: 0 1 1 1;");
        VBox content = new VBox(16, new VBox(0, Ui.legendStrip(row1), strip2),
            two(Ui.panel("Deliveries per day", Ui.small("on time and late or failed"), chartBox(dailyChart(d.daily()), 280)),
                Ui.panel("On-time rate and average delay", null, new VBox(chartBox(onTimeChart(d.daily()), 200), chartBox(delayChart(d.daily()), 150)))),
            two(Ui.panel("Where the plan runs slow", Ui.small("mean arrival vs planned, by town"), townTable(d.towns())),
                Ui.panel("By warehouse", null, warehouseTable(d.warehouses()))),
            two(Ui.panel("Drivers", Ui.small("lowest on-time rate first"), driverTable(d.drivers())),
                Ui.panel("Why deliveries failed", null, new VBox(chartBox(failureChart(d.failures()), 240),
                    head("Incidents per day"), chartBox(incidentChart(d.incidents()), 200)))));
        holder.getChildren().setAll(content);
    }

    private static Node head(String text) {
        HBox h = new HBox(Ui.label(text, "panel-head-title"));
        h.getStyleClass().add("panel-head");
        h.setStyle("-fx-border-color: -rule transparent -rule transparent; -fx-border-width: 1 0 1 0;");
        return h;
    }

    private static Node cell(String figure, String unit, String label, String note, String tone) {
        Label fig = Ui.legendFigure(figure);
        if (tone != null) {
            fig.getStyleClass().add(tone);
        }
        Node f = unit == null ? fig : new HBox(2, fig, Ui.label(unit, "legend-unit"));
        if (f instanceof HBox h) {
            h.setAlignment(javafx.geometry.Pos.BASELINE_LEFT);
        }
        return Ui.legendCell(f, label, Ui.legendNote(note));
    }

    private static GridPane two(Node a, Node b) {
        GridPane g = new GridPane();
        g.setHgap(16);
        ColumnConstraints c = new ColumnConstraints();
        c.setPercentWidth(50);
        g.getColumnConstraints().addAll(c, c);
        g.addRow(0, a, b);
        GridPane.setValignment(a, javafx.geometry.VPos.TOP);
        GridPane.setValignment(b, javafx.geometry.VPos.TOP);
        return g;
    }

    private static Node chartBox(Node chart, double height) {
        StackPane p = new StackPane(chart);
        p.setPrefHeight(height);
        p.setMinHeight(height);
        p.setStyle("-fx-padding: 8 12 8 8;");
        return p;
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private static String dayLabel(Object day) {
        return LocalDate.parse(String.valueOf(day)).format(DAY);
    }

    private Node dailyChart(List<Map<String, Object>> daily) {
        CategoryAxis x = new CategoryAxis();
        NumberAxis y = new NumberAxis();
        y.setLabel("shipments");
        StackedBarChart<String, Number> chart = new StackedBarChart<>(x, y);
        XYChart.Series<String, Number> onTime = new XYChart.Series<>();
        onTime.setName("On time");
        XYChart.Series<String, Number> late = new XYChart.Series<>();
        late.setName("Late or failed");
        for (Map<String, Object> d : daily) {
            onTime.getData().add(new XYChart.Data<>(dayLabel(d.get("day")), Sql.num(d.get("on_time"))));
            late.getData().add(new XYChart.Data<>(dayLabel(d.get("day")), Sql.num(d.get("late_or_failed"))));
        }
        chart.getData().addAll(List.of(onTime, late));
        chart.setAnimated(false);
        chart.setCategoryGap(3);
        chart.setLegendSide(Side.TOP);
        return chart;
    }

    private Node onTimeChart(List<Map<String, Object>> daily) {
        CategoryAxis x = new CategoryAxis();
        NumberAxis y = new NumberAxis(50, 100, 10);
        y.setLabel("on time %");
        LineChart<String, Number> chart = new LineChart<>(x, y);
        XYChart.Series<String, Number> rate = new XYChart.Series<>();
        rate.setName("On-time rate %");
        for (Map<String, Object> d : daily) {
            double delivered = Sql.num(d.get("on_time")) + Sql.num(d.get("late_or_failed"));
            if (delivered > 0) {
                rate.getData().add(new XYChart.Data<>(dayLabel(d.get("day")), Math.max(50, 100.0 * Sql.num(d.get("on_time")) / delivered)));
            }
        }
        chart.getData().add(rate);
        chart.setCreateSymbols(false);
        chart.setAnimated(false);
        chart.setLegendVisible(false);
        return chart;
    }

    private Node delayChart(List<Map<String, Object>> daily) {
        CategoryAxis x = new CategoryAxis();
        x.setTickLabelsVisible(false);
        NumberAxis y = new NumberAxis();
        y.setLabel("avg delay min");
        BarChart<String, Number> chart = new BarChart<>(x, y);
        XYChart.Series<String, Number> delay = new XYChart.Series<>();
        delay.setName("Avg delay of late (min)");
        for (Map<String, Object> d : daily) {
            delay.getData().add(new XYChart.Data<>(dayLabel(d.get("day")), Sql.num(d.get("avg_late"))));
        }
        chart.getData().add(delay);
        chart.setAnimated(false);
        chart.setLegendVisible(false);
        chart.setCategoryGap(3);
        chart.setStyle("CHART_COLOR_1: #e8b48f;");
        delay.getData().forEach(dd -> dd.nodeProperty().addListener((o, a, nd) -> {
            if (nd != null) {
                nd.setStyle("-fx-bar-fill: rgba(185,82,15,.45);");
            }
        }));
        return chart;
    }

    private Node failureChart(List<Map<String, Object>> failures) {
        NumberAxis x = new NumberAxis();
        CategoryAxis y = new CategoryAxis();
        BarChart<Number, String> chart = new BarChart<>(x, y);
        XYChart.Series<Number, String> s = new XYChart.Series<>();
        s.setName("Failed deliveries");
        for (Map<String, Object> f : failures) {
            s.getData().add(new XYChart.Data<>(Sql.num(f.get("n")), String.valueOf(f.get("reason"))));
        }
        chart.getData().add(s);
        chart.setAnimated(false);
        chart.setLegendVisible(false);
        s.getData().forEach(dd -> dd.nodeProperty().addListener((o, a, nd) -> {
            if (nd != null) {
                nd.setStyle("-fx-bar-fill: #8e5a2b;");
            }
        }));
        return chart;
    }

    private Node incidentChart(List<Map<String, Object>> incidents) {
        CategoryAxis x = new CategoryAxis();
        NumberAxis y = new NumberAxis();
        StackedBarChart<String, Number> chart = new StackedBarChart<>(x, y);
        TreeSet<String> days = new TreeSet<>();
        Map<String, Map<String, Double>> byType = new LinkedHashMap<>();
        for (Map<String, Object> r : incidents) {
            String day = String.valueOf(r.get("day"));
            days.add(day);
            byType.computeIfAbsent(String.valueOf(r.get("type")), k -> new LinkedHashMap<>()).put(day, Sql.num(r.get("n")));
        }
        for (Map.Entry<String, Map<String, Double>> e : byType.entrySet()) {
            XYChart.Series<String, Number> s = new XYChart.Series<>();
            s.setName(Fmt.humanize(e.getKey()));
            for (String day : days) {
                s.getData().add(new XYChart.Data<>(dayLabel(day), e.getValue().getOrDefault(day, 0.0)));
            }
            chart.getData().add(s);
        }
        chart.setAnimated(false);
        chart.setLegendSide(Side.TOP);
        chart.setCategoryGap(3);
        return chart;
    }

    private Node townTable(List<Map<String, Object>> towns) {
        TableView<Map<String, Object>> t = Ui.table(null);
        t.getColumns().addAll(List.of(
            Ui.col("Town", 140, m -> String.valueOf(m.get("town"))),
            Ui.colR("Stops", 60, m -> String.valueOf(n(m.get("stops")))),
            Ui.nodeCol("Avg vs plan", 90, m -> {
                int v = (int) Sql.num(m.get("avg_arrival_delay"));
                Label l = Ui.label(Fmt.delta(v));
                if (v > 5) {
                    l.getStyleClass().addAll("band-HIGH", "strong");
                }
                return l;
            }),
            Ui.colR("Within 15 min", 100, m -> Fmt.one(Sql.num(m.get("within_15"))) + "%"),
            Ui.nodeCol("", 140, m -> Ui.progress((int) Sql.num(m.get("within_15"))))));
        t.setItems(FXCollections.observableArrayList(towns));
        t.setPlaceholder(Ui.muted("Not enough stops in range."));
        Ui.fitRows(t, 12);
        return t;
    }

    private Node warehouseTable(List<Map<String, Object>> rows) {
        TableView<Map<String, Object>> t = Ui.table(m -> {
            warehouse.getItems().stream().filter(w -> w != null && w.id == n(m.get("id"))).findFirst().ifPresent(warehouse::setValue);
            load();
        });
        t.getColumns().addAll(List.of(
            Ui.nodeCol("Warehouse", 180, m -> new HBox(6, Ui.gridRef(String.valueOf(m.get("code"))), Ui.label(String.valueOf(m.get("name"))))),
            Ui.colR("Trips", 60, m -> String.valueOf(n(m.get("trips")))),
            Ui.colR("Delivered", 80, m -> String.valueOf(n(m.get("delivered")))),
            Ui.colR("On time", 80, m -> m.get("on_time_rate") == null ? "—" : Fmt.one(Sql.num(m.get("on_time_rate"))) + "%"),
            Ui.colR("Avg delay", 80, m -> n(m.get("avg_late")) + " min"),
            Ui.colR("Duration vs plan", 120, m -> Fmt.ratioDelta(Sql.numOrNull(m.get("efficiency"))))));
        t.setItems(FXCollections.observableArrayList(rows));
        Ui.fitRows(t, 8);
        return t;
    }

    private Node driverTable(List<Map<String, Object>> rows) {
        TableView<Map<String, Object>> t = Ui.table(m -> go(new DriverDetailScreen(n(m.get("id")))));
        t.getColumns().addAll(List.of(
            Ui.col("Driver", 170, m -> String.valueOf(m.get("full_name"))),
            Ui.colR("Trips", 60, m -> String.valueOf(n(m.get("trips")))),
            Ui.colR("Delivered", 80, m -> String.valueOf(n(m.get("delivered")))),
            Ui.colR("Failed", 60, m -> String.valueOf(n(m.get("failed")))),
            Ui.colR("On time", 80, m -> m.get("on_time_rate") == null ? "—" : Fmt.one(Sql.num(m.get("on_time_rate"))) + "%")));
        t.setItems(FXCollections.observableArrayList(rows));
        t.setPrefHeight(420);
        return t;
    }

    /** Writes the filtered trips to a CSV file chosen by the user (java.io, UTF-8, quoted fields). */
    private void export() {
        ReportDao.Filter f = filter();
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export trips");
        chooser.setInitialFileName("sadak-trips-" + f.from() + "-to-" + f.to() + ".csv");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv"));
        File file = chooser.showSaveDialog(holder.getScene().getWindow());
        if (file == null) {
            return;
        }
        Ui.actWith(() -> {
            List<Map<String, Object>> rows = Db.read(() -> app.reports.tripsForExport(f));
            try (BufferedWriter buffered = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8);
                 PrintWriter out = new PrintWriter(buffered)) {
                out.println("code,warehouse,vehicle,driver,status,planned_start,actual_start,actual_end,planned_min,actual_min,stops,delivered,failed,late,incidents,risk_score");
                for (Map<String, Object> r : rows) {
                    List<String> cells = new ArrayList<>();
                    for (Object v : r.values()) {
                        cells.add(csv(v));
                    }
                    out.println(String.join(",", cells));
                }
            } catch (IOException e) {
                throw new com.sadak.desktop.core.BusinessException("Could not write " + file.getName() + ": " + e.getMessage());
            }
            return rows.size() + " trips written to " + file.getName();
        }, null);
    }

    private static String csv(Object v) {
        if (v == null) {
            return "";
        }
        String s = String.valueOf(v);
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
