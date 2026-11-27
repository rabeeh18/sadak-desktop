package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Incident;
import com.sadak.desktop.model.IncidentStatus;
import com.sadak.desktop.model.IncidentType;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.ui.IncidentCards;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TableView;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.time.Instant;
import java.util.List;

/** The incident board: open, being handled and closed today; full history below. */
public class IncidentsScreen extends Screen {

    private final VBox open = column();
    private final VBox handling = column();
    private final VBox closed = column();
    private final ComboBox<IncidentStatus> status = new ComboBox<>();
    private final ComboBox<IncidentType> type = new ComboBox<>();
    private TableView<Incident> history;
    private final Button complaints = Ui.btn("Customer complaints", "phone", () -> go(new ComplaintsScreen()), "btn-quiet");

    @Override
    public String navKey() {
        return "incidents";
    }

    private static VBox column() {
        VBox v = new VBox(10);
        v.getStyleClass().add("icol");
        return v;
    }

    @Override
    public Node build() {
        GridPane board = new GridPane();
        board.setHgap(16);
        for (int i = 0; i < 3; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(33.33);
            board.getColumnConstraints().add(cc);
        }
        board.addRow(0, open, handling, closed);

        history = Ui.table(i -> go(new IncidentScreen(i.id)));
        history.getColumns().addAll(List.of(
            Ui.nodeCol("Incident", 200, i -> Ui.two(i.type.label(), i.code, "link")),
            Ui.nodeCol("Status", 120, i -> Ui.incidentStatus(i.status)),
            Ui.col("Trip", 90, i -> i.tripCode == null ? "" : i.tripCode),
            Ui.col("Opened", 120, i -> Fmt.dateTime(i.detectedAt)),
            Ui.col("Took", 100, i -> i.resolvedAt != null ? Fmt.between(i.detectedAt, i.resolvedAt) : "—"),
            Ui.col("Outcome", 320, i -> i.resolution == null ? "—" : i.resolution)));
        history.setPrefHeight(460);
        List<IncidentStatus> statuses = new java.util.ArrayList<>();
        statuses.add(null);
        statuses.addAll(List.of(IncidentStatus.values()));
        status.getItems().setAll(statuses);
        status.setConverter(TripsScreen.conv(s -> s == null ? "Any" : s.label()));
        List<IncidentType> types = new java.util.ArrayList<>();
        types.add(null);
        types.addAll(List.of(IncidentType.values()));
        type.getItems().setAll(types);
        type.setConverter(TripsScreen.conv(t -> t == null ? "Any" : t.label()));
        HBox filters = new HBox(12, Ui.field("Status", status, null), Ui.field("Type", type, null), Ui.btn("Apply", null, this::loadHistory));
        filters.getStyleClass().add("filters");
        TitledPane all = new TitledPane("All incidents · history and filters", new VBox(filters, history));
        all.setExpanded(false);
        all.expandedProperty().addListener((o, a, b) -> {
            if (b) {
                loadHistory();
            }
        });

        load();
        on(Events.IncidentChanged.class, e -> load());
        on(Events.DeskChanged.class, e -> load());
        return Ui.page(
            Ui.pageHead(null, null, "Incidents",
                "Problems that need a person: Will be late, Off route, GPS lost, Truck stuck, Hasn't left yet, Breakdown. Each has one main fix.",
                complaints),
            board, all);
    }

    private void load() {
        Instant dayStart = Fmt.today().atStartOfDay(Fmt.ZONE).toInstant();
        Ui.load(() -> Db.read(() -> new Object[] {app.incidentDao.openBySeverity(), app.incidentDao.recentlyClosed(40),
            app.complaintDao.countOpen(null)}), d -> {
            @SuppressWarnings("unchecked") List<Incident> openList = (List<Incident>) d[0];
            @SuppressWarnings("unchecked") List<Incident> closedList = ((List<Incident>) d[1]).stream()
                .filter(i -> i.resolvedAt != null && !i.resolvedAt.isBefore(dayStart)).limit(12).toList();
            List<Incident> fresh = openList.stream().filter(i -> i.status == IncidentStatus.DETECTED).toList();
            List<Incident> taken = openList.stream().filter(i -> i.status == IncidentStatus.IN_PROGRESS).toList();
            fill(open, "Open", fresh, false, "Nothing waiting. Press a \"Simulate a problem\" button on a trip in the control tower to see one appear.");
            fill(handling, "Being handled", taken, false, "Press \"I'm on it\" on an incident to take it.");
            fill(closed, "Closed today", closedList, true, "None yet today.");
            long c = (long) d[2];
            complaints.setText("Customer complaints" + (c > 0 ? "  " + c : ""));
        });
    }

    private void fill(VBox col, String title, List<Incident> list, boolean done, String empty) {
        HBox head = new HBox(6, Ui.label(title, "icol-title"), Ui.grow(), Ui.muted(String.valueOf(list.size())));
        col.getChildren().setAll(head);
        if (list.isEmpty()) {
            col.getChildren().add(Ui.wrap(empty, "small", "muted"));
        }
        for (Incident i : list) {
            col.getChildren().add(IncidentCards.boardCard(app, i, done, this::load));
        }
    }

    private void loadHistory() {
        IncidentStatus s = status.getValue();
        IncidentType t = type.getValue();
        Ui.load(() -> Db.read(() -> app.incidentDao.history(t, 300)).stream().filter(i -> s == null || i.status == s).toList(),
            list -> history.setItems(FXCollections.observableArrayList(list)));
    }
}
