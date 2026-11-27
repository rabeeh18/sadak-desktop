package com.sadak.desktop;

import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.ComplaintDao;
import com.sadak.desktop.dao.DriverDao;
import com.sadak.desktop.dao.IncidentDao;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.dao.MaintenanceDao;
import com.sadak.desktop.dao.ReportDao;
import com.sadak.desktop.dao.SettingsDao;
import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.dao.TripDao;
import com.sadak.desktop.dao.UserDao;
import com.sadak.desktop.dao.VehicleDao;
import com.sadak.desktop.dao.WarehouseDao;
import com.sadak.desktop.db.AppConfig;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.db.SchemaManager;
import com.sadak.desktop.demo.ClockKeeper;
import com.sadak.desktop.demo.DemoDesk;
import com.sadak.desktop.demo.DemoFactory;
import com.sadak.desktop.demo.DemoOperations;
import com.sadak.desktop.demo.DemoSeeder;
import com.sadak.desktop.demo.HistoryGenerator;
import com.sadak.desktop.live.EtaCalculator;
import com.sadak.desktop.live.LiveFleet;
import com.sadak.desktop.live.LocationIngestion;
import com.sadak.desktop.live.MonitoringService;
import com.sadak.desktop.live.RiskEngine;
import com.sadak.desktop.live.SimulationEngine;
import com.sadak.desktop.service.Audit;
import com.sadak.desktop.service.CustomerHelpService;
import com.sadak.desktop.service.Events;
import com.sadak.desktop.service.FleetService;
import com.sadak.desktop.service.IncidentService;
import com.sadak.desktop.service.NotificationService;
import com.sadak.desktop.service.RecommendationService;
import com.sadak.desktop.service.RoutingService;
import com.sadak.desktop.service.Session;
import com.sadak.desktop.service.SettingsService;
import com.sadak.desktop.service.ShipmentService;
import com.sadak.desktop.service.TripService;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Builds every object the app needs and runs the background jobs. Plain constructor wiring: no framework.
 */
public final class AppContext {

    private static final Logger log = Logger.getLogger(AppContext.class.getName());

    public final AppConfig config;
    public final SimClock clock = new SimClock();

    public final WarehouseDao warehouseDao = new WarehouseDao();
    public final VehicleDao vehicleDao = new VehicleDao();
    public final DriverDao driverDao = new DriverDao();
    public final TripDao tripDao = new TripDao(warehouseDao, vehicleDao, driverDao);
    public final ShipmentDao shipmentDao = new ShipmentDao();
    public final IncidentDao incidentDao = new IncidentDao();
    public final ComplaintDao complaintDao = new ComplaintDao();
    public final MaintenanceDao maintenanceDao = new MaintenanceDao();
    public final SettingsDao settingsDao = new SettingsDao();
    public final LogDao logDao = new LogDao();
    public final UserDao userDao = new UserDao();
    public final ReportDao reports = new ReportDao();

    public final Audit audit;
    public final SettingsService settings;
    public final RoutingService routing;
    public final NotificationService notifications;
    public final FleetService fleet;
    public final TripService trips;
    public final ShipmentService shipments;
    public final RecommendationService recommendations;
    public final IncidentService incidents;
    public final CustomerHelpService help;

    public final LiveFleet live;
    public final LocationIngestion ingestion;
    public final EtaCalculator eta = new EtaCalculator();
    public final RiskEngine risk;
    public final MonitoringService monitoring;
    public final SimulationEngine simulation;

    public final ClockKeeper clockKeeper;
    public final DemoFactory demoFactory;
    public final DemoSeeder seeder;
    public final DemoOperations operations;
    public final DemoDesk desk;

    private ScheduledExecutorService scheduler;
    private volatile boolean running;

    public AppContext(AppConfig config) {
        this.config = config;
        Fmt.use(clock);
        audit = new Audit(logDao, clock);
        settings = new SettingsService(settingsDao, logDao, clock);
        routing = new RoutingService(config);
        notifications = new NotificationService(logDao, userDao, clock);
        fleet = new FleetService(warehouseDao, vehicleDao, driverDao, maintenanceDao, tripDao, audit, clock);
        trips = new TripService(tripDao, shipmentDao, vehicleDao, driverDao, warehouseDao, fleet, routing, logDao, audit, clock);
        shipments = new ShipmentService(shipmentDao, warehouseDao, audit, clock);
        recommendations = new RecommendationService(tripDao, vehicleDao, driverDao, shipmentDao, clock);
        incidents = new IncidentService(incidentDao, tripDao, trips, shipments, recommendations, notifications, settings, audit, clock);
        help = new CustomerHelpService(shipmentDao, complaintDao, notifications, audit, clock);
        live = new LiveFleet(tripDao, clock);
        ingestion = new LocationIngestion(live, trips, settings, vehicleDao, logDao, clock);
        risk = new RiskEngine(settings);
        monitoring = new MonitoringService(live, tripDao, shipmentDao, logDao, eta, risk, incidents, settings, clock);
        simulation = new SimulationEngine(live, ingestion, trips, tripDao, clock);
        monitoring.useScenarios(id -> simulation.scenarioOf(id).name());
        clockKeeper = new ClockKeeper(clock, settings);
        demoFactory = new DemoFactory(shipmentDao);
        seeder = new DemoSeeder(warehouseDao, vehicleDao, driverDao, userDao, shipmentDao, tripDao, trips, demoFactory,
            new HistoryGenerator(), clock, clockKeeper, config.getInt("demo.history-days"));
        operations = new DemoOperations(warehouseDao, vehicleDao, driverDao, tripDao, shipmentDao, maintenanceDao, userDao,
            trips, fleet, demoFactory, clock, clockKeeper);
        desk = new DemoDesk(warehouseDao, userDao, shipmentDao, complaintDao, help, clock);
        accounts = new com.sadak.desktop.demo.DemoAccounts(userDao, warehouseDao, driverDao, tripDao, complaintDao, desk);
    }

    public final com.sadak.desktop.demo.DemoAccounts accounts;

    /** Creates the schema if needed, seeds the demo on an empty database, loads the live fleet. */
    public void prepare(Consumer<String> progress) {
        progress.accept("Checking the database");
        SchemaManager.ensureSchema();
        clockKeeper.restore();
        if (seeder.needed()) {
            progress.accept("Building a fresh day in Punjab (about a minute the first time)");
            seeder.seed();
        }
        progress.accept("Setting up warehouse desks");
        desk.setUp();
        progress.accept("Loading trucks on the road");
        live.loadAll();
    }

    public void startJobs() {
        scheduler = Executors.newScheduledThreadPool(3, r -> {
            Thread t = new Thread(() -> {
                Session.markSystemThread();
                r.run();
            }, "sadak-jobs");
            t.setDaemon(true);
            return t;
        });
        running = true;
        every(1000, simulation::tick);
        every(4000, monitoring::cycle);
        every(5000, ingestion::flush);
        every(15_000, clockKeeper::save);
        every(10_000, operations::run);
        every(60_000, desk::tick);
        every(60_000, routing::saveCache);
        every(3_600_000, ingestion::applyRetention);
    }

    private void every(long millis, Runnable job) {
        scheduler.scheduleWithFixedDelay(() -> {
            if (!running) {
                return;
            }
            try {
                job.run();
            } catch (RuntimeException e) {
                log.log(Level.WARNING, "Background job failed: " + e.getMessage(), e);
            }
        }, millis, millis, TimeUnit.MILLISECONDS);
    }

    /** "Reset the demo": everything is replaced by a fresh day. */
    public synchronized void resetDemo(Consumer<String> progress) {
        running = false;
        try {
            Thread.sleep(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        simulation.forgetAll();
        monitoring.forgetAll();
        ingestion.forgetAll();
        live.forgetAll();
        operations.forgetAll();
        progress.accept("Clearing the old day");
        SchemaManager.recreate();
        settings.reload();
        clock.restore(java.time.Instant.now(), clock.speed(), false);
        progress.accept("Building a fresh day in Punjab");
        seeder.seed();
        desk.setUp();
        live.loadAll();
        audit.record("DEMO_RESET", "SYSTEM", "demo", "Demo data reset to a fresh day");
        running = true;
        Events.publish(new Events.DemoReset());
    }

    public void shutdown() {
        running = false;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        try {
            ingestion.flush();
            clockKeeper.save();
            routing.saveCache();
        } catch (RuntimeException e) {
            log.warning("Could not save state on exit: " + e.getMessage());
        }
        Db.shutdown();
    }
}
