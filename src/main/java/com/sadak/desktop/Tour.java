package com.sadak.desktop;

import com.sadak.desktop.db.Db;
import com.sadak.desktop.ui.screens.AnalyticsScreen;
import com.sadak.desktop.ui.screens.ComplaintsScreen;
import com.sadak.desktop.ui.screens.FleetScreen;
import com.sadak.desktop.ui.screens.IncidentsScreen;
import com.sadak.desktop.ui.screens.NewShipmentScreen;
import com.sadak.desktop.ui.screens.PlanningScreen;
import com.sadak.desktop.ui.screens.ShipmentScreen;
import com.sadak.desktop.ui.screens.ShipmentsScreen;
import com.sadak.desktop.ui.screens.TripScreen;
import com.sadak.desktop.ui.screens.TripsScreen;
import com.sadak.desktop.ui.screens.VehicleScreen;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Development aid: with {@code -Dsadak.tour=<folder>} the app visits every screen by itself and saves a
 * screenshot of each into the folder. Off unless the property is set.
 */
final class Tour {

    private static final Logger log = Logger.getLogger(Tour.class.getName());

    private Tour() {
    }

    static void startIfAsked(Scene scene) {
        String dir = System.getProperty("sadak.tour");
        if (dir == null) {
            return;
        }
        Thread t = new Thread(() -> {
            if (Boolean.getBoolean("sadak.tour.report")) {
                ReportTour.run(scene, new File(dir));
            } else {
                run(scene, new File(dir));
            }
        }, "sadak-tour");
        t.setDaemon(true);
        t.start();
    }

    private static void run(Scene scene, File dir) {
        try {
            dir.mkdirs();
            waitFor(() -> SadakApp.ctx() != null && scene.getRoot().lookup(".login-sheet") != null && scene.getRoot().lookup(".progress-bar") == null, 300);
            sleep(1500);
            shot(scene, dir, "01-login");
            AppContext app = SadakApp.ctx();
            fx(() -> SadakApp.signIn(app.accounts.dispatcher()));
            sleep(9000);
            shot(scene, dir, "02-tower");
            long tripId = app.monitoring.summaries().isEmpty() ? 0 : app.monitoring.summaries().get(0).tripId();
            if (tripId > 0) {
                fx(() -> ((javafx.scene.Node) scene.getRoot().lookup(".trip-row")).getOnMouseClicked().handle(null));
                sleep(4000);
                shot(scene, dir, "03-tower-trip");
            }
            if (tripId > 0) {
                // Back navigation rebuilds the previous screen: the tower must show its trip list again.
                fx(() -> SadakApp.shell().go(new TripScreen(tripId)));
                sleep(3000);
                fx(() -> SadakApp.shell().back());
                sleep(4000);
                shot(scene, dir, "03a-back-to-tower");
                fx(() -> SadakApp.shell().toggleNotifications());
                sleep(1500);
                shot(scene, dir, "03a2-notifications");
                fx(() -> SadakApp.shell().toggleNotifications());
            }
            if (tripId > 0) {
                // The demo's main path: a breakdown opens an incident; sending the replacement fixes it.
                app.simulation.apply(tripId, com.sadak.desktop.live.SimulationEngine.Scenario.BREAKDOWN);
                sleep(6000);
                shot(scene, dir, "03b-tower-breakdown");
                var incident = Db.read(() -> app.incidentDao.findOpen(tripId, com.sadak.desktop.model.IncidentType.BREAKDOWN));
                if (incident.isPresent()) {
                    long incidentId = incident.get().id;
                    fx(() -> SadakApp.shell().go(new com.sadak.desktop.ui.screens.IncidentScreen(incidentId)));
                    sleep(4000);
                    shot(scene, dir, "03c-incident-breakdown");
                    String done = app.incidents.sendReplacement(incidentId, null, null);
                    log.info("Tour: " + done);
                    fx(() -> SadakApp.shell().go(new com.sadak.desktop.ui.screens.IncidentScreen(incidentId)));
                    sleep(4000);
                    shot(scene, dir, "03d-incident-fixed");
                } else {
                    log.warning("Tour: no breakdown incident opened");
                }
            }
            List<Object[]> pages = new ArrayList<>();
            pages.add(new Object[] {"04-trips", (Supplier<?>) TripsScreen::new});
            if (tripId > 0) {
                pages.add(new Object[] {"05-trip", (Supplier<?>) () -> new TripScreen(tripId)});
            }
            pages.add(new Object[] {"06-incidents", (Supplier<?>) IncidentsScreen::new});
            pages.add(new Object[] {"07-planning", (Supplier<?>) PlanningScreen::new});
            pages.add(new Object[] {"08-shipments", (Supplier<?>) ShipmentsScreen::new});
            long shipmentId = Db.read(() -> app.shipmentDao.search(null, null, null, 1).get(0).id);
            pages.add(new Object[] {"09-shipment", (Supplier<?>) () -> new ShipmentScreen(shipmentId)});
            pages.add(new Object[] {"10-new-shipment", (Supplier<?>) () -> new NewShipmentScreen(null)});
            pages.add(new Object[] {"11-fleet", (Supplier<?>) FleetScreen::new});
            pages.add(new Object[] {"12-drivers", (Supplier<?>) () -> new FleetScreen("drivers")});
            pages.add(new Object[] {"13-warehouses", (Supplier<?>) () -> new FleetScreen("warehouses")});
            pages.add(new Object[] {"14-workshop", (Supplier<?>) () -> new FleetScreen("maintenance")});
            long vehicleId = Db.read(() -> app.vehicleDao.all().get(0).id);
            pages.add(new Object[] {"15-vehicle", (Supplier<?>) () -> new VehicleScreen(vehicleId)});
            pages.add(new Object[] {"16-analytics", (Supplier<?>) AnalyticsScreen::new});
            pages.add(new Object[] {"17-complaints", (Supplier<?>) ComplaintsScreen::new});
            for (Object[] p : pages) {
                @SuppressWarnings("unchecked") Supplier<com.sadak.desktop.ui.Screen> make = (Supplier<com.sadak.desktop.ui.Screen>) p[1];
                fx(() -> SadakApp.shell().open(make.get()));
                sleep(((String) p[0]).contains("analytics") || ((String) p[0]).contains("planning") || ((String) p[0]).contains("trip") ? 6000 : 3500);
                shot(scene, dir, (String) p[0]);
            }
            // Trips list → a trip → back: the filters must not have doubled.
            fx(() -> SadakApp.shell().open(new TripsScreen()));
            sleep(2500);
            if (tripId > 0) {
                fx(() -> SadakApp.shell().go(new TripScreen(tripId)));
                sleep(2500);
                fx(() -> SadakApp.shell().back());
                sleep(2500);
                @SuppressWarnings("unchecked")
                var combo = (javafx.scene.control.ComboBox<Object>) scene.getRoot().lookup(".combo-box");
                log.info("Tour: trips status filter has " + (combo == null ? -1 : combo.getItems().size()) + " entries after back (expect 5)");
                shot(scene, dir, "04c-trips-after-back");
            }
            long warehouseId = Db.read(() -> app.warehouseDao.byCode("PTA").orElseThrow().id);
            fx(() -> SadakApp.signIn(app.accounts.warehouseAccount(warehouseId)));
            sleep(4000);
            shot(scene, dir, "18-desk");
            var drivers = app.accounts.driverOptions();
            if (!drivers.isEmpty()) {
                long driverId = drivers.get(0).driverId();
                fx(() -> SadakApp.signIn(app.accounts.driverAccount(driverId)));
                sleep(3000);
                shot(scene, dir, "19-driver");
            }
            var out = Db.read(() -> app.shipmentDao.byStatus(com.sadak.desktop.model.ShipmentStatus.OUT_FOR_DELIVERY));
            if (!out.isEmpty()) {
                var s = out.get(0);
                fx(() -> SadakApp.track(s.trackingNo, s.destPin));
                sleep(6000);
                shot(scene, dir, "20-track");
            }
            log.info("Tour finished: " + dir);
            if (Boolean.getBoolean("sadak.tour.exit")) {
                fx(Platform::exit);
            }
        } catch (Exception e) {
            log.severe("Tour failed: " + e);
            e.printStackTrace();
        }
    }

    static void fx(Runnable r) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                r.run();
            } finally {
                done.countDown();
            }
        });
        done.await();
    }

    static void shot(Scene scene, File dir, String name) throws Exception {
        WritableImage[] img = new WritableImage[1];
        fx(() -> img[0] = scene.snapshot(null));
        PixelReader px = img[0].getPixelReader();
        int w = (int) img[0].getWidth();
        int h = (int) img[0].getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, px.getArgb(x, y));
            }
        }
        ImageIO.write(out, "png", new File(dir, name + ".png"));
        log.info("Saved " + name);
    }

    static void waitFor(java.util.function.BooleanSupplier ok, int seconds) {
        for (int i = 0; i < seconds * 2 && !ok.getAsBoolean(); i++) {
            sleep(500);
        }
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
