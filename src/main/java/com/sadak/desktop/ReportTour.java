package com.sadak.desktop;

import com.sadak.desktop.db.Db;
import com.sadak.desktop.live.SimulationEngine;
import com.sadak.desktop.model.Complaint;
import com.sadak.desktop.model.IncidentType;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.ui.screens.AnalyticsScreen;
import com.sadak.desktop.ui.screens.ComplaintScreen;
import com.sadak.desktop.ui.screens.FleetScreen;
import com.sadak.desktop.ui.screens.IncidentScreen;
import com.sadak.desktop.ui.screens.IncidentsScreen;
import com.sadak.desktop.ui.screens.NewShipmentScreen;
import com.sadak.desktop.ui.screens.PlanningScreen;
import com.sadak.desktop.ui.screens.ShipmentsScreen;
import com.sadak.desktop.ui.screens.TripScreen;
import com.sadak.desktop.ui.screens.TripsScreen;
import com.sadak.desktop.ui.screens.VehicleScreen;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Labeled;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Region;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;

import static com.sadak.desktop.Tour.fx;
import static com.sadak.desktop.Tour.shot;
import static com.sadak.desktop.Tour.sleep;
import static com.sadak.desktop.Tour.waitFor;

/**
 * Development aid for the project report: with {@code -Dsadak.tour=<folder> -Dsadak.tour.report=true} the app
 * walks through every screen and the main workflows (breakdown and replacement, booking, tracking, a customer
 * complaint reaching the desk, refused input) and saves the screenshots the report uses.
 */
final class ReportTour {

    private static final Logger log = Logger.getLogger(ReportTour.class.getName());

    private ReportTour() {
    }

    static void run(Scene scene, File dir) {
        try {
            dir.mkdirs();
            waitFor(() -> SadakApp.ctx() != null && scene.getRoot().lookup(".login-sheet") != null && scene.getRoot().lookup(".progress-bar") == null, 300);
            sleep(1500);
            AppContext app = SadakApp.ctx();
            shot(scene, dir, "01-signin");
            Node warehouses = query(() -> picker(scene, "Warehouse"));
            Node drivers = query(() -> picker(scene, "Driver"));
            click(head(warehouses));
            sleep(2000);
            shot(scene, dir, "03-signin-warehouses");
            click(head(warehouses));
            click(head(drivers));
            sleep(2000);
            shot(scene, dir, "02-signin-drivers");

            // ------------------------------------------------ customer: tracking, a refused lookup, a complaint
            Shipment parcel = Db.read(() -> app.shipmentDao.byStatus(ShipmentStatus.OUT_FOR_DELIVERY)).stream()
                .filter(s -> !Db.read(() -> app.complaintDao.openExists(s.id))).findFirst().orElseThrow();
            fx(() -> button(scene, "Track a parcel").fire());
            sleep(800);
            fx(() -> {
                List<TextField> fields = all(scene, TextField.class);
                fields.get(0).setText(parcel.trackingNo);
                fields.get(1).setText(parcel.destPin);
            });
            sleep(500);
            shot(scene, dir, "20-track-form");
            fx(() -> SadakApp.track(parcel.trackingNo, "000000"));
            sleep(3000);
            shot(scene, dir, "30-err-wrong-pin");
            fx(() -> SadakApp.track(parcel.trackingNo, parcel.destPin));
            sleep(7000);
            full(scene, dir, "21-track-result");
            openProblem(scene, "12345");
            sleep(3000);
            fx(() -> bottom(scene));
            sleep(800);
            shot(scene, dir, "31-err-phone");
            openProblem(scene, null);
            fx(() -> {
                all(scene, TextField.class).stream().filter(t -> "98765 43210".equals(t.getPromptText())).findFirst().orElseThrow().setText("98140 22517");
                bottom(scene);
            });
            sleep(800);
            shot(scene, dir, "22-track-help");
            fx(() -> sendButton(scene).fire());
            sleep(3500);
            fx(() -> bottom(scene));
            sleep(800);
            shot(scene, dir, "23-complaint-sent");

            // ------------------------------------------------ dispatcher
            fx(() -> SadakApp.signIn(app.accounts.dispatcher()));
            sleep(10000);
            shot(scene, dir, "04-tower");
            long tripId = app.monitoring.summaries().stream()
                .filter(t -> "LOW".equals(t.riskBand()) && "IN_PROGRESS".equals(t.status()) && t.stopsDone() > 0).findFirst()
                .orElse(app.monitoring.summaries().get(0)).tripId();
            fx(() -> {
                for (Node n : scene.getRoot().lookupAll(".trip-row")) {
                    if (tripId == (n.getUserData() instanceof Long l ? l : -1L)) {
                        n.getOnMouseClicked().handle(null);
                        return;
                    }
                }
                ((Node) scene.getRoot().lookup(".trip-row")).getOnMouseClicked().handle(null);
            });
            sleep(4500);
            shot(scene, dir, "05-tower-trip");
            fx(() -> SadakApp.shell().toggleNotifications());
            sleep(1500);
            shot(scene, dir, "27-notifications");
            fx(() -> SadakApp.shell().toggleNotifications());
            long shownTrip = tripId;
            app.simulation.apply(shownTrip, SimulationEngine.Scenario.BREAKDOWN);
            sleep(10000);
            shot(scene, dir, "06-tower-breakdown");
            fx(() -> SadakApp.shell().open(new IncidentsScreen()));
            sleep(4000);
            shot(scene, dir, "07-incidents");
            var incident = Db.read(() -> app.incidentDao.findOpen(shownTrip, IncidentType.BREAKDOWN));
            if (incident.isPresent()) {
                long incidentId = incident.get().id;
                fx(() -> SadakApp.shell().go(new IncidentScreen(incidentId)));
                sleep(4500);
                full(scene, dir, "08-incident-detail");
                app.incidents.acknowledge(incidentId);
                log.info("Report tour: " + app.incidents.sendReplacement(incidentId, null, null));
                fx(() -> SadakApp.shell().go(new IncidentScreen(incidentId)));
                sleep(4500);
                full(scene, dir, "09-incident-fixed");
            } else {
                log.warning("Report tour: no breakdown incident opened");
            }
            page(scene, dir, "10-trips", TripsScreen::new, 5000, false);
            page(scene, dir, "11-trip-detail", () -> new TripScreen(shownTrip), 6000, true);
            page(scene, dir, "12-planning", PlanningScreen::new, 6000, false);
            page(scene, dir, "13-shipments", ShipmentsScreen::new, 4000, false);

            NewShipmentScreen form = new NewShipmentScreen(null);
            fx(() -> SadakApp.shell().open(form));
            sleep(4000);
            Warehouse ludhiana = Db.read(() -> app.warehouseDao.byCode("LDH").orElseThrow());
            fx(() -> {
                @SuppressWarnings("unchecked") ComboBox<Warehouse> from = (ComboBox<Warehouse>) get(form, "from");
                from.getItems().stream().filter(w -> w.id == ludhiana.id).findFirst().ifPresent(w -> from.getSelectionModel().select(w));
                ((TextField) get(form, "recipient")).setText("Harleen Kaur");
                ((TextField) get(form, "phone")).setText("98154 30217");
                ((TextField) get(form, "destName")).setText("Kaur Medical Store");
                ((TextField) get(form, "address")).setText("Main Bazaar, Khanna");
                ((TextField) get(form, "pin")).setText("141401");
                ((TextField) get(form, "weight")).setText("85");
                ((TextField) get(form, "lat")).setText("30.70468");
                ((TextField) get(form, "lng")).setText("76.22186");
                ((DatePicker) get(form, "day")).setValue(java.time.LocalDate.ofInstant(app.clock.now(), com.sadak.desktop.core.Fmt.ZONE).minusDays(1));
                ((TextField) get(form, "time")).setText("18:00");
            });
            sleep(1000);
            fx(() -> button(scene, "Book shipment").fire());
            sleep(2500);
            shot(scene, dir, "34-err-rule");
            sleep(6000);
            fx(() -> ((DatePicker) get(form, "day")).setValue(java.time.LocalDate.ofInstant(app.clock.now(), com.sadak.desktop.core.Fmt.ZONE).plusDays(1)));
            sleep(800);
            full(scene, dir, "14-shipment-new");
            fx(() -> button(scene, "Book shipment").fire());
            sleep(4500);
            full(scene, dir, "28-booked");

            page(scene, dir, "15-vehicles", FleetScreen::new, 4000, false);
            long vehicleId = Db.read(() -> app.vehicleDao.all().get(0).id);
            page(scene, dir, "16-vehicle-detail", () -> new VehicleScreen(vehicleId), 4500, true);
            page(scene, dir, "17-workshop", () -> new FleetScreen("maintenance"), 4000, false);
            page(scene, dir, "19-drivers", () -> new FleetScreen("drivers"), 4000, false);
            page(scene, dir, "18-analytics", AnalyticsScreen::new, 8000, true);

            // ------------------------------------------------ the desk that received the complaint
            Optional<Complaint> filed = Db.read(() -> app.complaintDao.forShipment(parcel.id)).stream().findFirst();
            fx(() -> SadakApp.signIn(app.accounts.warehouseAccount(parcel.originWarehouseId)));
            sleep(5000);
            full(scene, dir, "24-desk");
            if (filed.isPresent()) {
                long cid = filed.get().id;
                fx(() -> SadakApp.shell().go(new ComplaintScreen(cid)));
                sleep(4000);
                full(scene, dir, "25-complaint");
            }

            // ------------------------------------------------ the driver who drives by hand
            var manual = app.accounts.driverOptions().stream().filter(d -> d.manual()).findFirst()
                .or(() -> app.accounts.driverOptions().stream().findFirst());
            if (manual.isPresent()) {
                fx(() -> SadakApp.signIn(app.accounts.driverAccount(manual.get().driverId())));
                sleep(4000);
                full(scene, dir, "26a-driver-ready");
                fx(() -> all(scene, Button.class).stream().filter(b -> "Start trip".equals(b.getText())).findFirst().ifPresent(Button::fire));
                sleep(6000);
                full(scene, dir, "26-driver");
            }
            log.info("Report tour finished: " + dir);
            if (Boolean.getBoolean("sadak.tour.exit")) {
                fx(javafx.application.Platform::exit);
            }
        } catch (Exception e) {
            log.severe("Report tour failed: " + e);
            e.printStackTrace();
        }
    }

    // ---------------------------------------------------------------- helpers

    private static void page(Scene scene, File dir, String name, java.util.function.Supplier<com.sadak.desktop.ui.Screen> make,
                             long wait, boolean tall) throws Exception {
        fx(() -> SadakApp.shell().open(make.get()));
        sleep(wait);
        if (tall) {
            full(scene, dir, name);
        } else {
            shot(scene, dir, name);
        }
    }

    /** Opens "Report a problem" on the tracking page, fills it in and, with a phone number, sends it. */
    private static void openProblem(Scene scene, String phone) throws InterruptedException {
        fx(() -> {
            List<Node> opts = List.copyOf(scene.getRoot().lookupAll(".trk-opt"));
            opts.get(2).getOnMouseClicked().handle(null);
        });
        sleep(600);
        fx(() -> {
            all(scene, ToggleButton.class).stream().filter(t -> "Running late".equals(t.getText())).findFirst().orElseThrow().setSelected(true);
            all(scene, TextArea.class).stream().filter(t -> t.getPromptText() != null && t.getPromptText().startsWith("Tell us")).findFirst().orElseThrow()
                .setText("The parcel was promised for this afternoon and the shop closes at six. Can the driver come before that?");
            if (phone != null) {
                all(scene, TextField.class).stream().filter(t -> "98765 43210".equals(t.getPromptText())).findFirst().orElseThrow().setText(phone);
                sendButton(scene).fire();
            }
        });
    }

    private static Button sendButton(Scene scene) {
        return all(scene, Button.class).stream().filter(b -> b.getText() != null && b.getText().startsWith("Send to the")).findFirst().orElseThrow();
    }

    /** The sign-in card that opens into a list (a VBox), found by its title. */
    private static Node picker(Scene scene, String title) {
        for (Node n : scene.getRoot().lookupAll(".demo-role")) {
            if (n instanceof javafx.scene.layout.VBox v) {
                for (Node t : v.lookupAll(".demo-role-title")) {
                    if (t instanceof Labeled l && title.equals(l.getText())) {
                        return v;
                    }
                }
            }
        }
        throw new IllegalStateException("No sign-in card " + title);
    }

    private static Node head(Node picker) {
        return ((javafx.scene.Parent) picker).getChildrenUnmodifiable().get(0);
    }

    private static void click(Node n) throws InterruptedException {
        fx(() -> n.getOnMouseClicked().handle((MouseEvent) null));
    }

    private static Button button(Scene scene, String text) {
        return all(scene, Button.class).stream().filter(b -> text.equals(b.getText())).findFirst().orElseThrow();
    }

    private static <T> List<T> all(Scene scene, Class<T> type) {
        List<T> out = new java.util.ArrayList<>();
        collect(scene.getRoot(), type, out);
        return out;
    }

    private static <T> void collect(Node n, Class<T> type, List<T> out) {
        if (!n.isVisible()) {
            return;
        }
        if (type.isInstance(n)) {
            out.add(type.cast(n));
        }
        if (n instanceof ScrollPane sp && sp.getContent() != null) {
            collect(sp.getContent(), type, out);
        } else if (n instanceof javafx.scene.Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                collect(c, type, out);
            }
        }
    }

    private static void bottom(Scene scene) {
        for (ScrollPane sp : all(scene, ScrollPane.class)) {
            if (sp.getStyleClass().contains("page-scroll")) {
                sp.setVvalue(sp.getVmax());
            }
        }
    }

    private static Object get(Object target, String name) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static <T> T query(java.util.function.Supplier<T> work) throws InterruptedException {
        Object[] box = new Object[1];
        Tour.fx(() -> box[0] = work.get());
        @SuppressWarnings("unchecked") T t = (T) box[0];
        return t;
    }

    /**
     * Saves the whole page, not only the part in the window: the window above the page (the top bar) and then
     * the page's content drawn at its full height.
     */
    private static void full(Scene scene, File dir, String name) throws Exception {
        WritableImage[] parts = new WritableImage[2];
        double[] top = new double[1];
        fx(() -> {
            ScrollPane page = all(scene, ScrollPane.class).stream().filter(s -> s.getStyleClass().contains("page-scroll")).findFirst().orElse(null);
            parts[0] = scene.snapshot(null);
            if (page != null && page.getContent() instanceof Region content
                && content.getHeight() > page.getViewportBounds().getHeight() + 4) {
                top[0] = page.localToScene(0, 0).getY();
                SnapshotParameters p = new SnapshotParameters();
                p.setFill(javafx.scene.paint.Color.web("#ece9dc"));
                parts[1] = content.snapshot(p, null);
            }
        });
        if (parts[1] == null) {
            shot(scene, dir, name);
            return;
        }
        int w = (int) parts[0].getWidth();
        int head = (int) Math.round(top[0]);
        int h = head + (int) parts[1].getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        PixelReader a = parts[0].getPixelReader();
        for (int y = 0; y < head; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, a.getArgb(x, y));
            }
        }
        PixelReader b = parts[1].getPixelReader();
        int cw = Math.min(w, (int) parts[1].getWidth());
        for (int y = 0; y < (int) parts[1].getHeight(); y++) {
            for (int x = 0; x < cw; x++) {
                out.setRGB(x, head + y, b.getArgb(x, y));
            }
        }
        ImageIO.write(out, "png", new File(dir, name + ".png"));
        log.info("Saved " + name + " (full page " + w + "x" + h + ")");
    }
}
