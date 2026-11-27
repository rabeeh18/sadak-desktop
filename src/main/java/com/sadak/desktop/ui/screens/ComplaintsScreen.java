package com.sadak.desktop.ui.screens;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.Complaint;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Ui;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.List;

/** Customer complaints: open ones and the recently resolved, with the reply each customer saw. */
public class ComplaintsScreen extends Screen {

    private final StackPane holder = new StackPane();

    @Override
    public String navKey() {
        return shell().user().isWarehouse() ? "desk" : "incidents";
    }

    @Override
    public Node build() {
        holder.getChildren().setAll(Ui.empty(null, "Loading…"));
        load();
        on(Events.DeskChanged.class, e -> load());
        boolean desk = shell().user().isWarehouse();
        return Ui.page(Ui.pageHead(desk ? "Desk" : "Incidents", this::back, "Customer complaints",
            desk ? "Problems customers reported about parcels from your warehouse."
                : "Problems customers reported on the tracking page. Each warehouse desk handles its own; ones sent to dispatch need you."), holder);
    }

    static Node status(Complaint c) {
        HBox h = new HBox(4);
        if (c.status == Complaint.Status.NEW) {
            h.getChildren().add(Ui.tag("New", "red"));
        } else if (c.status == Complaint.Status.IN_PROGRESS) {
            h.getChildren().add(Ui.tag("With " + c.handledBy, "ochre"));
        } else {
            h.getChildren().add(Ui.tag("Resolved", "green"));
        }
        if (c.sentToDispatch) {
            h.getChildren().add(Ui.tag("Sent to dispatch", "blue"));
        }
        return h;
    }

    private void load() {
        Long scope = shell().user().isWarehouse() ? shell().user().warehouseId : null;
        Ui.load(() -> Db.read(() -> app.complaintDao.forWarehouse(scope, 200)), list -> {
            List<Complaint> open = list.stream().filter(Complaint::isOpen).toList();
            List<Complaint> resolved = list.stream().filter(c -> !c.isOpen()).limit(40).toList();
            TableView<Complaint> o = Ui.table(c -> go(new ComplaintScreen(c.id)));
            o.getColumns().addAll(List.of(
                Ui.nodeCol("Complaint", 320, c -> Ui.two(c.code + " · " + c.category.label(), "“" + c.message + "”", "strong")),
                Ui.col("Parcel", 110, c -> c.trackingNo),
                Ui.col("Warehouse", 130, c -> c.warehouseName),
                Ui.nodeCol("Status", 200, ComplaintsScreen::status),
                Ui.col("Reported", 100, c -> Fmt.ago(c.createdAt))));
            o.setItems(FXCollections.observableArrayList(open));
            o.setPlaceholder(Ui.empty("All clear", "No open complaints."));
            Ui.fitRows(o, 20);
            TableView<Complaint> r = Ui.table(c -> go(new ComplaintScreen(c.id)));
            r.getColumns().addAll(List.of(
                Ui.col("Complaint", 200, c -> c.code + " · " + c.category.label()),
                Ui.col("Parcel", 110, c -> c.trackingNo),
                Ui.col("Warehouse", 130, c -> c.warehouseName),
                Ui.col("Reply to the customer", 320, c -> c.reply),
                Ui.col("Resolved", 160, c -> Fmt.when(c.resolvedAt) + " · " + c.handledBy)));
            r.setItems(FXCollections.observableArrayList(resolved));
            r.setPlaceholder(Ui.muted("Nothing resolved yet."));
            Ui.fitRows(r, 20);
            holder.getChildren().setAll(new VBox(16, Ui.panel("Open", Ui.small(open.size() + " open"), o), Ui.panel("Recently resolved", null, r)));
        });
    }
}
