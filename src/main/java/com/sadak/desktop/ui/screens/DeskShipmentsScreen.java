package com.sadak.desktop.ui.screens;

import com.sadak.desktop.db.Db;
import com.sadak.desktop.ui.Ui;
import javafx.scene.Node;

/** The desk's shipment list: only parcels leaving this warehouse. */
public class DeskShipmentsScreen extends ShipmentsScreen {

    @Override
    public String navKey() {
        return "desk-shipments";
    }

    @Override
    protected Long scope() {
        return shell().user().warehouseId;
    }

    @Override
    protected Node head() {
        return headWith("Shipments", Ui.btn("Book a parcel", "plus", () -> shell().open(new NewShipmentScreen(scope())), "btn-primary"));
    }

    @Override
    protected void subtitle(long waiting) {
        String name = Db.read(() -> app.warehouseDao.get(scope()).name);
        sub.setText("Parcels leaving " + name + ". " + waiting + " waiting for planning.");
    }
}
