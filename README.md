# Sadak

**Sadak: fleet operations control tower**, a Java desktop application. Live trucks on a map of Punjab,
an ETA for every stop, rules that give each trip a light, incidents with one recommended fix,
replacement trucks for breakdowns, planning, fleet, analytics, warehouse desks, the driver screen and
customer tracking.

| Layer | Built with |
|---|---|
| User interface | **JavaFX 21** (scenes, layouts, controls, TableView, ListView, charts, dialogs, FXML, CSS, event handlers); the live map is a Leaflet sheet inside a JavaFX `WebView` |
| Data access | **Plain JDBC**: one DAO class per table, `PreparedStatement`, `ResultSet`, own connection pool, manual transactions |
| Database | **MySQL 8.4** in Docker |
| Background work | `ScheduledExecutorService`, an in-process event bus delivered after commit |

The project report is in [docs/Sadak_Project_Report.pdf](docs/Sadak_Project_Report.pdf); its source
(HTML, diagrams, screenshots) is in `report/`.

## Running it

1. **Database.** MySQL runs in Docker as the container `sadak-mysql` (database `sadak`, user `sadak`).
   It was created with:
   ```
   docker run -d --name sadak-mysql --restart unless-stopped -p 3306:3306 -e MYSQL_ROOT_PASSWORD=sadak-root-local -e MYSQL_DATABASE=sadak -e MYSQL_USER=sadak -e MYSQL_PASSWORD=sadak-local -v sadak-mysql-data:/var/lib/mysql mysql:8.4
   ```
   The app starts Docker Desktop and the container by itself if they are not running.
2. **Open the app.** Double-click **Sadak** on the Desktop (or `dist\Sadak\Sadak.lnk`).
   The first start creates the tables and builds a demo day (about 20 seconds).
3. **Rebuild** after changing code: `powershell -ExecutionPolicy Bypass -File packaging\build-app.ps1`.
   For development: `mvnw javafx:run`.

Settings live in `%USERPROFILE%\.sadak\sadak.properties` (database address, routing server); the log is
`%USERPROFILE%\.sadak\sadak.log.0`.

## What to try

- **Dispatcher**: the control tower. Click a truck, then *Simulate a problem → Breakdown*. An incident
  opens; *Send replacement truck* moves the remaining cargo and stops to the best free truck in one
  transaction.
- **Warehouse**: a desk sees its own departures, failed parcels coming back, customer complaints and notes.
- **Driver**: Gurpreet's trip waits for you at every stop; record deliveries or report a breakdown.
- **Track a parcel**: tracking number and PIN, ETA, a privacy-safe map, notes and complaints.
- *Reset the demo* on the sign-in screen starts a fresh day.

## Where the course topics are

| Topic | Where |
|---|---|
| OOP, packages, classes, interfaces, nested classes, records, enums | `model`, `core`, `live` (e.g. `LiveTrip.OpenStop`, `RiskAssessment.Contribution`, `Db.Work`) |
| Method and constructor overloading | `Ui.light(String,int)` / `Ui.light(RiskBand,int)`, `Icons.of(...)`, `TripStop()` / `TripStop(...)`, `Db.tx(Work)` / `Db.tx(VoidWork)` |
| Exception handling | `BusinessException`, `NotFoundException`, `DataException` (MySQL error codes → duplicate key, deadlock, lost update), retries in `Db.newTx` and `IncidentService.detect` |
| Collections and generics | `LiveFleet` (`ConcurrentHashMap`), `LiveTrip` (`ArrayDeque` pace window), `RoutingService` (LRU `LinkedHashMap`), `Sql.RowMapper<T>`, `Comparator` chains |
| File handling | `AppConfig` (reads and writes the `.properties` file), CSV export in `AnalyticsScreen` (`BufferedWriter`, `PrintWriter`) |
| Serialization | `RoutingService` saves fetched road routes with `ObjectOutputStream` to `routes.cache` and reads them back on start |
| Logging | `java.util.logging` everywhere, written to the console and to `sadak.log` |
| JDBC | `db/Db` (connection pool on `DriverManager`, `setAutoCommit(false)`, `commit`, `rollback`), `db/Sql` (`PreparedStatement`, `ResultSet`, batch inserts), `dao/*` |
| DAO pattern | one class per table in `dao`: `TripDao`, `ShipmentDao`, `IncidentDao`, ... |
| Transactions and locking | `SELECT ... FOR UPDATE` row locks (`VehicleDao.lock`), optimistic locking with a `version` column (`TripDao.update`), unique indexes on generated columns for "one open incident per trip" |
| JavaFX | `SadakApp` (life cycle: `init`, `start`, `stop`), `Shell`, `ui/screens/*` (BorderPane, GridPane, HBox, VBox, StackPane, TableView, ListView, charts, ComboBox, DatePicker, CheckBox, dialogs and alerts, event handlers), `theme.css` |
| FXML | Fleet › Drivers › *Add a driver*: `ui/fxml/AddDriver.fxml` with `AddDriverController` (`@FXML` fields, `initialize()`, `onAction="#add"`) |
| ListView | the notifications list under the bell (`Shell`), with a custom `ListCell` |
