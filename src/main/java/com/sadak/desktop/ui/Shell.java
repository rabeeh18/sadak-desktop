package com.sadak.desktop.ui;

import com.sadak.desktop.AppContext;
import com.sadak.desktop.SadakApp;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.User;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.service.Session;
import com.sadak.desktop.ui.screens.AnalyticsScreen;
import com.sadak.desktop.ui.screens.DeskScreen;
import com.sadak.desktop.ui.screens.DeskShipmentsScreen;
import com.sadak.desktop.ui.screens.FleetScreen;
import com.sadak.desktop.ui.screens.IncidentScreen;
import com.sadak.desktop.ui.screens.IncidentsScreen;
import com.sadak.desktop.ui.screens.NewShipmentScreen;
import com.sadak.desktop.ui.screens.PlanningScreen;
import com.sadak.desktop.ui.screens.ShipmentsScreen;
import com.sadak.desktop.ui.screens.TowerScreen;
import com.sadak.desktop.ui.screens.TripsScreen;
import com.sadak.desktop.ui.screens.ComplaintScreen;
import javafx.animation.FadeTransition;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import javafx.util.Duration;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

/**
 * The window frame for signed-in staff: the top bar (mark, navigation, simulated clock, notifications,
 * user) over the current screen, with toasts in the bottom-right corner.
 */
public class Shell {

    private record NavItem(String key, String label, String icon, Supplier<Screen> screen) {
    }

    private final AppContext app = SadakApp.ctx();
    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final VBox toasts = new VBox(8);
    private final StackPane layers = new StackPane();
    private final HBox nav = new HBox(2);
    private final Deque<Screen> history = new ArrayDeque<>();
    private Screen current;
    private final Label incidentCount = Ui.label("", "count-badge");
    private final Label noteCount = Ui.label("", "dot-badge");
    private VBox notesPopover;
    private final User user;
    private List<NavItem> items;
    private final java.util.List<Runnable> cleanups = new java.util.ArrayList<>();

    public Shell(User user) {
        this.user = user;
        root.setTop(topBar());
        root.setCenter(content);
        toasts.setAlignment(Pos.BOTTOM_RIGHT);
        toasts.setPickOnBounds(false);
        toasts.setMaxSize(StackPane.USE_PREF_SIZE, StackPane.USE_PREF_SIZE);
        StackPane.setAlignment(toasts, Pos.BOTTOM_RIGHT);
        StackPane.setMargin(toasts, new javafx.geometry.Insets(16));
        layers.getChildren().addAll(root, toasts);
        Ui.useToaster(t -> toast(t[0], t[1], t[2]));
        cleanups.add(Events.on(Events.Notified.class, n -> Platform.runLater(() -> {
            if (!user.isWarehouse()) {
                toast(n.title(), n.body(), n.severity());
                refreshCounts();
            }
        })));
        cleanups.add(Events.on(Events.IncidentChanged.class, n -> Platform.runLater(this::refreshCounts)));
        refreshCounts();
    }

    public Node view() {
        return layers;
    }

    public void start() {
        go(user.isWarehouse() ? new DeskScreen() : new TowerScreen());
    }

    // ---------------------------------------------------------------- navigation

    public void go(Screen next) {
        if (current != null) {
            history.push(current);
            current.dispose();
        }
        show(next);
    }

    /** Opens a top-level section: clears the back history. */
    public void open(Screen next) {
        history.forEach(Screen::dispose);
        history.clear();
        if (current != null) {
            current.dispose();
        }
        show(next);
    }

    public void back() {
        if (history.isEmpty()) {
            return;
        }
        if (current != null) {
            current.dispose();
        }
        Screen previous = history.pop();
        show(rebuild(previous));
    }

    /** Screens are rebuilt on return so they show fresh data. */
    private Screen rebuild(Screen s) {
        return s;
    }

    private void show(Screen next) {
        current = next;
        content.getChildren().setAll(next.build());
        markNav(next.navKey());
    }

    /** Opens an object by its link ("incident:12", "complaint:4"), as notifications do. */
    public void openLink(String link) {
        if (link == null) {
            return;
        }
        if (link.startsWith("incident:")) {
            go(new IncidentScreen(Long.parseLong(link.substring(9))));
        } else if (link.startsWith("complaint:")) {
            go(new ComplaintScreen(Long.parseLong(link.substring(10))));
        }
    }

    // ---------------------------------------------------------------- top bar

    private Node topBar() {
        HBox bar = new HBox(24);
        bar.getStyleClass().add("topbar");
        bar.setAlignment(Pos.CENTER_LEFT);
        Node brand = Brand.mark(28, "Sadak", user.isWarehouse() ? user.warehouseName : "Punjab · demo data");
        brand.setOnMouseClicked(e -> open(user.isWarehouse() ? new DeskScreen() : new TowerScreen()));
        brand.setStyle("-fx-cursor: hand;");
        nav.setAlignment(Pos.CENTER_LEFT);
        nav.setFillHeight(true);
        items = user.isWarehouse()
            ? List.of(
                new NavItem("desk", "Desk", "warehouse", DeskScreen::new),
                new NavItem("desk-shipments", "Shipments", "package", DeskShipmentsScreen::new),
                new NavItem("desk-book", "Book a parcel", "plus", () -> new NewShipmentScreen(user.warehouseId)))
            : List.of(
                new NavItem("tower", "Control tower", "map", TowerScreen::new),
                new NavItem("trips", "Trips", "route", TripsScreen::new),
                new NavItem("incidents", "Incidents", "triangle-alert", IncidentsScreen::new),
                new NavItem("planning", "Planning", "calendar-clock", PlanningScreen::new),
                new NavItem("shipments", "Shipments", "package", ShipmentsScreen::new),
                new NavItem("fleet", "Fleet", "truck", FleetScreen::new),
                new NavItem("analytics", "Analytics", "chart-column", AnalyticsScreen::new));
        for (NavItem item : items) {
            Button b = new Button(item.label());
            b.getStyleClass().setAll("nav-item");
            b.setGraphic(Icons.of(item.icon(), 16, Theme.INK_2));
            b.setMaxHeight(Double.MAX_VALUE);
            b.setUserData(item.key());
            b.setOnAction(e -> open(item.screen().get()));
            if (item.key().equals("incidents")) {
                b.setContentDisplay(javafx.scene.control.ContentDisplay.LEFT);
                HBox withCount = new HBox(6, Ui.label("Incidents"), incidentCount);
                withCount.setAlignment(Pos.CENTER_LEFT);
                b.setText(null);
                HBox g = new HBox(6, Icons.of(item.icon(), 16, Theme.INK_2), withCount);
                g.setAlignment(Pos.CENTER_LEFT);
                b.setGraphic(g);
            }
            nav.getChildren().add(b);
        }
        HBox right = new HBox(12);
        right.setAlignment(Pos.CENTER_RIGHT);
        if (!user.isWarehouse()) {
            right.getChildren().addAll(simClock(), bell());
        }
        right.getChildren().add(userMenu());
        right.setMinWidth(Region.USE_PREF_SIZE);
        HBox.setHgrow(right, Priority.ALWAYS);
        nav.getChildren().forEach(n -> ((Region) n).setMinWidth(Region.USE_PREF_SIZE));
        bar.getChildren().addAll(brand, nav, right);
        // As on the web edition: below 1600 px wide the menu drops its icons, below 1365 px the brand line too.
        bar.widthProperty().addListener((o, a, w) -> responsive(w.doubleValue(), brand));
        VBox top = new VBox(bar);
        return top;
    }

    private void responsive(double width, Node brand) {
        boolean icons = width >= 1600;
        for (Node n : nav.getChildren()) {
            if (n instanceof Button b && b.getGraphic() != null) {
                Node g = b.getGraphic();
                if (g instanceof HBox h && h.getChildren().size() == 2) {
                    h.getChildren().get(0).setVisible(icons);
                    h.getChildren().get(0).setManaged(icons);
                } else {
                    g.setVisible(icons);
                    g.setManaged(icons);
                }
            }
            ((Region) n).setStyle(icons ? "" : "-fx-padding: 0 9 0 9;");
        }
        Node sub = brand.lookup(".brand-sub");
        if (sub != null) {
            sub.setVisible(width >= 1365);
            sub.setManaged(width >= 1365);
        }
    }

    private void markNav(String key) {
        for (Node n : nav.getChildren()) {
            n.getStyleClass().remove("current");
            if (key.equals(n.getUserData())) {
                n.getStyleClass().add("current");
            }
        }
    }

    private Node simClock() {
        Label time = Ui.label("--:--", "figure", "simclock-time");
        Label date = Ui.label("", "simclock-date");
        Label zone = Ui.label("IST · simulated", "simclock-date");
        ComboBox<String> speed = new ComboBox<>();
        speed.getItems().addAll("1×", "10×", "30×", "60×", "120×");
        speed.setValue((int) app.clock.speed() + "×");
        speed.setStyle("-fx-font-size: 12px; -fx-min-height: 26px; -fx-pref-height: 26px;");
        speed.setOnAction(e -> {
            String v = speed.getValue().replace("×", "");
            app.clock.setSpeed(Double.parseDouble(v));
            Ui.load(() -> {
                app.clockKeeper.saveControls();
                return true;
            }, ok -> { });
        });
        Button toggle = new Button();
        toggle.getStyleClass().setAll("iconbtn");
        Runnable paint = () -> {
            toggle.setGraphic(Icons.of(app.clock.paused() ? "play" : "pause", 16, Theme.INK_2));
            time.getStyleClass().remove("paused");
            if (app.clock.paused()) {
                time.getStyleClass().add("paused");
            }
        };
        toggle.setOnAction(e -> {
            if (app.clock.paused()) {
                app.clock.resume();
            } else {
                app.clock.pause();
            }
            paint.run();
            Ui.load(() -> {
                app.clockKeeper.saveControls();
                return true;
            }, ok -> { });
        });
        paint.run();
        Runnable tick = () -> {
            time.setText(Fmt.time(app.clock.now()));
            date.setText(Fmt.clockDate(app.clock.now()));
        };
        tick.run();
        Timeline t = new Timeline(new KeyFrame(Duration.millis(500), e -> tick.run()));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        cleanups.add(t::stop);
        VBox dates = new VBox(0, date, zone);
        dates.setAlignment(Pos.CENTER_LEFT);
        time.setMinWidth(Region.USE_PREF_SIZE);
        dates.setMinWidth(Region.USE_PREF_SIZE);
        HBox box = new HBox(8, time, dates, speed, toggle);
        box.getStyleClass().add("simclock");
        box.setAlignment(Pos.CENTER_LEFT);
        box.setMinWidth(Region.USE_PREF_SIZE);
        box.setMaxHeight(Region.USE_PREF_SIZE);
        return box;
    }

    private Node bell() {
        Button bell = Ui.iconBtn("bell", "Notifications", this::toggleNotes);
        StackPane s = new StackPane(bell, noteCount);
        StackPane.setAlignment(noteCount, Pos.TOP_RIGHT);
        noteCount.setTranslateX(4);
        noteCount.setTranslateY(-2);
        noteCount.setMouseTransparent(true);
        return s;
    }

    /** Opens or closes the notifications list (the bell). */
    public void toggleNotifications() {
        toggleNotes();
    }

    private void toggleNotes() {
        if (notesPopover != null) {
            layers.getChildren().remove(notesPopover);
            notesPopover = null;
            return;
        }
        // A ListView with a custom cell: unread notifications get a dot; clicking one opens what it is about.
        javafx.scene.control.ListView<LogDao.Notification> list = new javafx.scene.control.ListView<>();
        list.setPlaceholder(Ui.empty(null, "Loading…"));
        list.setPrefHeight(440);
        list.setStyle("-fx-background-color: -paper; -fx-border-width: 0;");
        list.setCellFactory(lv -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(LogDao.Notification n, boolean empty) {
                super.updateItem(n, empty);
                setText(null);
                if (empty || n == null) {
                    setGraphic(null);
                    setStyle("-fx-background-color: -paper;");
                    return;
                }
                Label title = Ui.label((n.readAt() == null ? "● " : "") + n.title(), "strong");
                VBox item = new VBox(2, title, Ui.wrap(n.body(), "small", "muted"), Ui.small(Fmt.ago(n.createdAt())));
                item.setPrefWidth(320);
                setGraphic(item);
                setStyle("-fx-background-color: -paper; -fx-padding: 10 14 10 14; -fx-border-color: transparent transparent -rule-faint transparent;");
            }
        });
        list.setOnMouseClicked(e -> {
            LogDao.Notification n = list.getSelectionModel().getSelectedItem();
            if (n != null) {
                toggleNotes();
                openLink(n.link());
            }
        });
        HBox head = new HBox(12, Ui.label("Notifications", "panel-head-title"), Ui.grow(),
            Ui.btn("Mark all read", null, () -> Ui.act(() -> Db.tx(() -> app.logDao.markAllRead(user.id, app.clock.now())), null, () -> {
                toggleNotes();
                refreshCounts();
            }), "btn-sm", "btn-quiet"));
        head.getStyleClass().add("panel-head");
        VBox pop = new VBox(head, list);
        pop.getStyleClass().add("popover");
        pop.setMaxSize(360, 520);
        pop.setPrefWidth(360);
        StackPane.setAlignment(pop, Pos.TOP_RIGHT);
        StackPane.setMargin(pop, new javafx.geometry.Insets(62, 120, 0, 0));
        notesPopover = pop;
        layers.getChildren().add(pop);
        Ui.load(() -> Db.read(() -> app.logDao.notifications(user.id, 30)), notes -> {
            list.setPlaceholder(Ui.empty("Nothing new", "Incidents and complaints show up here."));
            list.setItems(javafx.collections.FXCollections.observableArrayList(notes));
        });
    }

    private Node userMenu() {
        VBox who = new VBox(0, Ui.label(user.fullName, "usermenu-name"),
            Ui.label(user.isWarehouse() ? "Warehouse desk" : user.role.label(), "usermenu-role"));
        Button out = Ui.iconBtn("log-out", "Sign out", SadakApp::signOut);
        HBox box = new HBox(8, who, out);
        box.getStyleClass().add("usermenu");
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    private void refreshCounts() {
        Ui.load(() -> Db.read(() -> new long[] {app.incidentDao.countOpen(), app.logDao.unread(user.id)}), c -> {
            incidentCount.setText(c[0] > 0 ? String.valueOf(c[0]) : "");
            incidentCount.setVisible(c[0] > 0);
            incidentCount.setManaged(c[0] > 0);
            noteCount.setText(c[1] > 0 ? String.valueOf(c[1]) : "");
            noteCount.setVisible(c[1] > 0);
        });
    }

    // ---------------------------------------------------------------- toasts

    public void toast(String title, String body, String severity) {
        VBox t = new VBox(2);
        t.getStyleClass().add("toast");
        HBox head = new HBox(6);
        head.setAlignment(Pos.CENTER_LEFT);
        if ("HIGH".equals(severity) || "CRITICAL".equals(severity)) {
            Label sev = Ui.label("CRITICAL".equals(severity) ? "CRITICAL" : "HIGH", "toast-sev");
            if ("CRITICAL".equals(severity)) {
                sev.getStyleClass().add("crit");
            }
            head.getChildren().add(sev);
        }
        Text tt = new Text(title);
        tt.getStyleClass().add("toast-title");
        tt.setStyle("-fx-font-weight: bold;");
        head.getChildren().add(new TextFlow(tt));
        t.getChildren().add(head);
        if (body != null && !body.isBlank()) {
            t.getChildren().add(Ui.wrap(body, "small", "ink-2"));
        }
        t.setOnMouseClicked(e -> toasts.getChildren().remove(t));
        toasts.getChildren().add(t);
        while (toasts.getChildren().size() > 4) {
            toasts.getChildren().remove(0);
        }
        PauseTransition stay = new PauseTransition(Duration.seconds(6));
        stay.setOnFinished(e -> {
            FadeTransition fade = new FadeTransition(Duration.millis(300), t);
            fade.setToValue(0);
            fade.setOnFinished(x -> toasts.getChildren().remove(t));
            fade.play();
        });
        stay.play();
    }

    public User user() {
        return user;
    }

    public void disposeAll() {
        if (current != null) {
            current.dispose();
        }
        history.forEach(Screen::dispose);
        history.clear();
        cleanups.forEach(Runnable::run);
        cleanups.clear();
        Session.signOut();
    }
}
