package com.sadak.desktop.ui.fxml;

import com.sadak.desktop.AppContext;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.model.Driver;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.util.StringConverter;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/** Controller of AddDriver.fxml: the fields are injected by the FXML loader, {@link #add} is its button's handler. */
public class AddDriverController {

    @FXML
    private TextField fullName;
    @FXML
    private TextField phone;
    @FXML
    private TextField licence;
    @FXML
    private DatePicker expiry;
    @FXML
    private ComboBox<Warehouse> warehouse;
    @FXML
    private Label error;
    @FXML
    private Button addButton;

    private AppContext app;
    private Consumer<Driver> onAdded = d -> { };

    /** Loads the form and returns its root node; the controller is set up with the data it needs. */
    public static Node load(AppContext app, List<Warehouse> warehouses, Consumer<Driver> onAdded) {
        try {
            FXMLLoader loader = new FXMLLoader(AddDriverController.class.getResource("/com/sadak/desktop/ui/fxml/AddDriver.fxml"));
            Node root = loader.load();
            AddDriverController c = loader.getController();
            c.app = app;
            c.onAdded = onAdded;
            c.warehouse.setItems(FXCollections.observableArrayList(warehouses));
            if (!warehouses.isEmpty()) {
                c.warehouse.setValue(warehouses.get(0));
            }
            return root;
        } catch (IOException e) {
            throw new IllegalStateException("Could not load AddDriver.fxml", e);
        }
    }

    /** Called by the FXML loader once the fields are injected. */
    @FXML
    private void initialize() {
        addButton.getStyleClass().setAll("btn", "btn-primary");
        expiry.setValue(Fmt.today().plusYears(3));
        warehouse.setConverter(new StringConverter<>() {
            @Override
            public String toString(Warehouse w) {
                return w == null ? "" : w.name;
            }

            @Override
            public Warehouse fromString(String s) {
                return null;
            }
        });
    }

    @FXML
    private void add(ActionEvent event) {
        error.setVisible(false);
        error.setManaged(false);
        if (warehouse.getValue() == null) {
            show("Choose the driver's home warehouse");
            return;
        }
        addButton.setDisable(true);
        String name = fullName.getText();
        String ph = phone.getText();
        String lic = licence.getText();
        var exp = expiry.getValue();
        long wh = warehouse.getValue().id;
        Ui.load(() -> {
            try {
                return app.fleet.createDriver(name, ph, lic, exp, wh);
            } catch (RuntimeException e) {
                javafx.application.Platform.runLater(() -> show(Ui.message(e)));
                return null;
            }
        }, d -> {
            addButton.setDisable(false);
            if (d != null) {
                Ui.toast("Driver added", d.fullName, null);
                onAdded.accept(d);
            }
        });
    }

    private void show(String message) {
        error.setText(message);
        error.setVisible(true);
        error.setManaged(true);
        addButton.setDisable(false);
    }
}
