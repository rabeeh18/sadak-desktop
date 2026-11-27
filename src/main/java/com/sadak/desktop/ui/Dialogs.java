package com.sadak.desktop.ui;

import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.layout.VBox;

import java.util.Optional;

/** Modal dialogs in the app's look: confirmations and small forms. */
public final class Dialogs {

    private Dialogs() {
    }

    public static boolean confirm(String title, String text) {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, text, ButtonType.OK, ButtonType.CANCEL);
        a.setHeaderText(title);
        style(a.getDialogPane());
        return a.showAndWait().filter(b -> b == ButtonType.OK).isPresent();
    }

    /** A form dialog; returns true when the user pressed the OK button. */
    public static boolean form(String title, String okLabel, Node... content) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle(title);
        d.setHeaderText(title);
        ButtonType ok = new ButtonType(okLabel, ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        VBox box = new VBox(10, content);
        box.setPrefWidth(380);
        d.getDialogPane().setContent(box);
        style(d.getDialogPane());
        Optional<ButtonType> r = d.showAndWait();
        return r.isPresent() && r.get() == ok;
    }

    private static void style(DialogPane pane) {
        var css = Dialogs.class.getResource("/com/sadak/desktop/ui/theme.css");
        if (css != null) {
            pane.getStylesheets().add(css.toExternalForm());
        }
        pane.setStyle("-fx-background-color: #fbfbf6;");
    }
}
