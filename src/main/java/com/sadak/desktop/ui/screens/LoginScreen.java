package com.sadak.desktop.ui.screens;

import com.sadak.desktop.SadakApp;
import com.sadak.desktop.demo.DemoAccounts;
import com.sadak.desktop.ui.Brand;
import com.sadak.desktop.ui.Icons;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Theme;
import com.sadak.desktop.ui.Ui;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.function.Consumer;

/** "Try the demo" (pick who you want to be) and "Track a parcel", as on the web sign-in page. */
public class LoginScreen extends Screen {

    private final VBox pane = new VBox(12);
    private final Button demoTab = tab("Try the demo", "play");
    private final Button trackTab = tab("Track a parcel", "package");

    @Override
    public Node build() {
        VBox sheet = new VBox(16);
        sheet.getStyleClass().add("login-sheet");
        sheet.setMaxWidth(500);
        sheet.setPrefWidth(500);
        sheet.setMaxHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        VBox collarText = new VBox(4, new javafx.scene.text.TextFlow(Brand.spaced("SADAK", 20)), Ui.muted("Deliveries across Punjab"));
        HBox collar = new HBox(12, Brand.gurmukhi(52), collarText);
        collar.setAlignment(Pos.TOP_LEFT);
        HBox tabs = new HBox(demoTab, trackTab);
        tabs.getStyleClass().addAll("tabs", "double-rule");
        demoTab.setMaxWidth(Double.MAX_VALUE);
        trackTab.setMaxWidth(Double.MAX_VALUE);
        javafx.scene.layout.HBox.setHgrow(demoTab, javafx.scene.layout.Priority.ALWAYS);
        javafx.scene.layout.HBox.setHgrow(trackTab, javafx.scene.layout.Priority.ALWAYS);
        demoTab.setOnAction(e -> showDemo());
        trackTab.setOnAction(e -> showTrack());
        sheet.getChildren().addAll(collar, tabs, pane);
        showDemo();
        StackPane center = new StackPane(sheet);
        center.setStyle("-fx-padding: 40 16 40 16; -fx-background-color: -ground;");
        ScrollPane sp = new ScrollPane(center);
        sp.setFitToWidth(true);
        sp.setFitToHeight(true);
        sp.getStyleClass().add("page-scroll");
        return sp;
    }

    private static Button tab(String text, String icon) {
        Button b = new Button(text);
        b.getStyleClass().setAll("tab-btn");
        b.setGraphic(Icons.of(icon, 15, Theme.INK_2));
        b.setStyle("-fx-font-size: 14px; -fx-padding: 12 8 11 8;");
        return b;
    }

    private void select(Button on, Button off) {
        on.getStyleClass().add("selected");
        off.getStyleClass().remove("selected");
    }

    private void showDemo() {
        select(demoTab, trackTab);
        pane.getChildren().setAll(Ui.wrap("Pick who you want to be. Everything is synthetic data, and trucks keep driving and dispatching by themselves.", "muted", "small"));
        HBox dispatcher = role("map", "Dispatcher", "The control tower: live trucks, problems and fixes.", false);
        dispatcher.setOnMouseClicked(e -> Ui.load(() -> app.accounts.dispatcher(), SadakApp::signIn));
        VBox warehouses = picker("warehouse", "Warehouse", "A warehouse desk: departures, returns, complaints. Pick which one.",
            list -> Ui.load(() -> app.accounts.warehouseOptions(), options -> {
                for (DemoAccounts.WarehouseOption w : options) {
                    HBox right = new HBox(6);
                    right.setAlignment(Pos.CENTER_RIGHT);
                    if (w.openComplaints() > 0) {
                        right.getChildren().add(Ui.tag(w.openComplaints() + (w.openComplaints() == 1 ? " complaint" : " complaints"), "red"));
                    }
                    right.getChildren().add(Ui.gridRef(w.code()));
                    HBox choice = choice(w.name(), w.trucksOut() + (w.trucksOut() == 1 ? " truck" : " trucks") + " on the road", right);
                    choice.setOnMouseClicked(e -> Ui.load(() -> app.accounts.warehouseAccount(w.warehouseId()), SadakApp::signIn));
                    list.getChildren().add(choice);
                }
                list.getChildren().add(note("Each desk sees only its own warehouse."));
            }));
        VBox drivers = picker("truck", "Driver", "The phone screen. Pick which driver you are.",
            list -> Ui.load(() -> app.accounts.driverOptions(), options -> {
                for (DemoAccounts.DriverOption d : options) {
                    HBox right = new HBox(6);
                    right.setAlignment(Pos.CENTER_RIGHT);
                    if (d.plate() != null) {
                        Label plate = Ui.plate(d.plate());
                        plate.getStyleClass().add("plate-sm");
                        right.getChildren().add(plate);
                    }
                    right.getChildren().add(Ui.tag(d.manual() ? "You drive it" : d.when(), d.manual() ? "blue" : "ink"));
                    HBox choice = choice(d.name(), d.city() + (d.tripCode() != null ? " · " + d.tripCode() : ""), right);
                    choice.setOnMouseClicked(e -> Ui.load(() -> app.accounts.driverAccount(d.driverId()), SadakApp::signIn));
                    list.getChildren().add(choice);
                }
                if (options.isEmpty()) {
                    list.getChildren().add(note("No driver has a trip right now."));
                }
                list.getChildren().add(note("Gurpreet's trip waits for you at every stop. The others drive and deliver by themselves, and you can record their stops too."));
            }));
        Button reset = new Button("Reset the demo");
        reset.getStyleClass().setAll("linklike");
        reset.setGraphic(Icons.of("refresh-cw", 13, Theme.INK_3));
        reset.setOnAction(e -> resetDemo());
        HBox resetRow = new HBox(reset);
        resetRow.setAlignment(Pos.CENTER_RIGHT);
        pane.getChildren().addAll(dispatcher, warehouses, drivers, resetRow);
    }

    private HBox role(String icon, String title, String text, boolean chevron) {
        VBox words = new VBox(2, Ui.label(title, "demo-role-title"), Ui.wrap(text, "muted", "small"));
        HBox box = new HBox(12, Icons.of(icon, 24, Theme.BLUE), words);
        HBox.setHgrow(words, javafx.scene.layout.Priority.ALWAYS);
        if (chevron) {
            box.getChildren().add(Icons.of("chevron-down", 18, Theme.INK_3));
        }
        box.getStyleClass().add("demo-role");
        return box;
    }

    /** A role that opens into a list of choices (the web edition's details/summary). */
    private VBox picker(String icon, String title, String text, Consumer<VBox> fill) {
        HBox head = role(icon, title, text, true);
        head.getStyleClass().remove("demo-role");
        head.setStyle("-fx-padding: 10 14 10 14; -fx-cursor: hand;");
        VBox list = new VBox(2);
        list.setStyle("-fx-border-color: -rule-soft transparent transparent transparent; -fx-padding: 6 8 10 8;");
        ScrollPane scroll = new ScrollPane(list);
        scroll.setFitToWidth(true);
        scroll.setMaxHeight(300);
        scroll.setVisible(false);
        scroll.setManaged(false);
        VBox box = new VBox(head, scroll);
        box.getStyleClass().add("demo-role");
        box.setStyle("-fx-padding: 0;");
        head.setOnMouseClicked(e -> {
            boolean open = !scroll.isVisible();
            scroll.setVisible(open);
            scroll.setManaged(open);
            box.getStyleClass().remove("open");
            if (open) {
                box.getStyleClass().add("open");
                list.getChildren().setAll(Ui.small("Loading…"));
                list.getChildren().clear();
                fill.accept(list);
            }
        });
        return box;
    }

    private HBox choice(String name, String sub, Node right) {
        VBox who = new VBox(1, Ui.label(name, "strong"), Ui.small(sub));
        HBox h = new HBox(10, who, Ui.grow(), right);
        h.getStyleClass().add("demo-choice");
        return h;
    }

    private Label note(String text) {
        Label l = Ui.wrap(text, "muted", "small");
        l.setStyle("-fx-padding: 6 8 0 8;");
        return l;
    }

    private void resetDemo() {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION,
            "Start the demo over? Everything that happened (trips, incidents, complaints) is replaced by a fresh day. Takes about 20 seconds.",
            ButtonType.OK, ButtonType.CANCEL);
        a.setHeaderText("Reset the demo");
        a.showAndWait().filter(b -> b == ButtonType.OK).ifPresent(b -> {
            Label status = Ui.label("Starting over…", "muted");
            pane.getChildren().setAll(status);
            Thread t = new Thread(() -> {
                try {
                    app.resetDemo(s -> Platform.runLater(() -> status.setText(s)));
                    Platform.runLater(() -> {
                        showDemo();
                        pane.getChildren().add(0, Ui.flash("The demo has started over: a fresh day with trucks on the road.", true));
                    });
                } catch (RuntimeException e) {
                    Platform.runLater(() -> status.setText("Reset failed: " + Ui.message(e)));
                }
            }, "sadak-reset");
            t.setDaemon(true);
            t.start();
        });
    }

    private void showTrack() {
        select(trackTab, demoTab);
        TextField number = new TextField();
        number.setPromptText("FL4100123");
        TextField pin = new TextField();
        pin.setPromptText("142001");
        Label error = Ui.label("", "text-road");
        error.setManaged(false);
        Button go = Ui.btn("Track parcel", "package", null, "btn-blue");
        go.setMaxWidth(Double.MAX_VALUE);
        Runnable submit = () -> {
            String n = number.getText().trim().toUpperCase();
            String p = pin.getText().trim();
            if (n.isEmpty() || !p.matches("\\d{6}")) {
                error.setText("Enter the tracking number and the 6-digit PIN code");
                error.setManaged(true);
                return;
            }
            SadakApp.track(n, p);
        };
        go.setOnAction(e -> submit.run());
        pin.setOnAction(e -> submit.run());
        pane.getChildren().setAll(
            Ui.wrap("Enter the tracking number from your receipt and the PIN code of the delivery address.", "muted", "small"),
            Ui.field("Tracking number", number, null),
            Ui.field("Delivery PIN code", pin, null),
            error, go);
        List.of(number).forEach(f -> Platform.runLater(f::requestFocus));
    }
}
