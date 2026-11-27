package com.sadak.desktop.ui;

import com.sadak.desktop.AppContext;
import com.sadak.desktop.SadakApp;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.model.Incident;
import com.sadak.desktop.model.IncidentStatus;
import com.sadak.desktop.model.IncidentType;
import com.sadak.desktop.ui.screens.IncidentScreen;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** An incident as a card with its one main fix, as on the web edition's tower and incident board. */
public final class IncidentCards {

    private IncidentCards() {
    }

    /** Runs the incident's main fix. */
    public static void fix(AppContext app, Incident i, Runnable after) {
        if (i.type == IncidentType.SLA_RISK) {
            Ui.actWith(() -> app.incidents.giveNewTime(i.id), after);
        } else if (i.type == IncidentType.BREAKDOWN) {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Send the recommended replacement truck?", ButtonType.OK, ButtonType.CANCEL);
            a.setHeaderText(i.code + " · " + i.title);
            a.showAndWait().filter(b -> b == ButtonType.OK)
                .ifPresent(b -> Ui.actWith(() -> app.incidents.sendReplacement(i.id, null, null), after));
        } else {
            SadakApp.shell().go(new IncidentScreen(i.id));
        }
    }

    public static Button fixButton(AppContext app, Incident i, Runnable after, String... styles) {
        Button b = Ui.btn(i.type.fix(), i.type.callsDriver() ? "phone" : null, () -> fix(app, i, after), styles);
        return b;
    }

    /** The card in the control tower's trip panel: what is wrong, the fix, "I'm on it", and a note box for calls. */
    public static Node tripCard(AppContext app, Incident i, String driverPhone, Runnable after) {
        boolean taken = i.status == IncidentStatus.IN_PROGRESS;
        VBox card = new VBox(6);
        card.getStyleClass().add("inc-card");
        if (taken) {
            card.getStyleClass().add("taken");
        }
        HBox top = new HBox(8, Ui.label(i.type.label().toUpperCase(), "inc-card-type"), Ui.grow(), Ui.incidentStatus(i.status));
        top.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        Label title = Ui.wrap(i.title, "small");
        title.setStyle("-fx-font-size: 13px;");
        HBox buttons = new HBox(6);
        if (i.type.callsDriver()) {
            Button call = Ui.btn(i.type.fix(), "phone", () -> Ui.toast("Driver's phone", driverPhone, null), "btn-sm", "btn-fix");
            buttons.getChildren().add(call);
        } else {
            buttons.getChildren().add(fixButton(app, i, after, "btn-sm", "btn-fix"));
        }
        if (!taken) {
            buttons.getChildren().add(Ui.btn("I'm on it", null, () -> Ui.act(() -> app.incidents.acknowledge(i.id),
                "It's yours: the incident shows as Being handled.", after), "btn-sm", "btn-quiet"));
        }
        buttons.getChildren().add(Ui.btn("More", null, () -> SadakApp.shell().go(new IncidentScreen(i.id)), "btn-sm", "btn-quiet"));
        card.getChildren().addAll(top, title, buttons);
        if (i.type.callsDriver()) {
            TextField said = new TextField();
            said.setPromptText("What did the driver say?");
            said.setStyle("-fx-font-size: 13px; -fx-min-height: 28px; -fx-padding: 4 8 4 8;");
            HBox.setHgrow(said, Priority.ALWAYS);
            Button close = Ui.btn("Close", null, () -> Ui.act(() -> app.incidents.driverCalled(i.id, said.getText()),
                "Call recorded and incident closed.", after), "btn-sm", "btn-quiet");
            said.setOnAction(e -> close.fire());
            card.getChildren().add(new HBox(6, said, close));
        }
        return card;
    }

    /** The card on the incident board (open, being handled, closed today). */
    public static Node boardCard(AppContext app, Incident i, boolean done, Runnable after) {
        VBox card = new VBox(4);
        card.getStyleClass().add("icard");
        if (done) {
            card.getStyleClass().add("closed");
        } else if (i.status == IncidentStatus.IN_PROGRESS) {
            card.getStyleClass().add("taken");
        }
        Label head = Ui.label(i.type.label() + (i.tripCode != null ? " · " + i.tripCode : ""), "icard-title");
        head.setOnMouseClicked(e -> SadakApp.shell().go(new IncidentScreen(i.id)));
        HBox top = new HBox(8, head, Ui.grow(), Ui.small(done ? Fmt.time(i.resolvedAt) : Fmt.ago(i.detectedAt)));
        Label text = Ui.wrap(done ? i.resolution : i.title, "ink-2");
        text.setStyle("-fx-font-size: 13px;");
        card.getChildren().addAll(top, text);
        if (!done && i.ownerUsername != null) {
            card.getChildren().add(Ui.small(i.ownerUsername + " is on it"));
        }
        if (!done) {
            HBox buttons = new HBox(6, fixButton(app, i, after, "btn-sm", "btn-fix"));
            if (i.status == IncidentStatus.DETECTED) {
                buttons.getChildren().add(Ui.btn("I'm on it", null, () -> Ui.act(() -> app.incidents.acknowledge(i.id),
                    "It's yours: the incident shows as Being handled.", after), "btn-sm", "btn-quiet"));
            }
            card.getChildren().add(buttons);
        }
        return card;
    }
}
