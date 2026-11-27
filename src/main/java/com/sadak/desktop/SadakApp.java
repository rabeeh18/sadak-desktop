package com.sadak.desktop;

import com.sadak.desktop.db.AppConfig;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.db.DockerDatabase;
import com.sadak.desktop.model.User;
import com.sadak.desktop.service.Session;
import com.sadak.desktop.ui.Brand;
import com.sadak.desktop.ui.Fonts;
import com.sadak.desktop.ui.Shell;
import com.sadak.desktop.ui.Theme;
import com.sadak.desktop.ui.Ui;
import com.sadak.desktop.ui.screens.DriverScreen;
import com.sadak.desktop.ui.screens.LoginScreen;
import com.sadak.desktop.ui.screens.TrackScreen;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.stage.Stage;

import java.io.IOException;
import java.nio.file.Files;
import java.util.logging.FileHandler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/**
 * The JavaFX application: life cycle (init, start, stop), the start-up screen, and switching between the
 * sign-in screen, the staff shell, the driver's phone screen and the customer tracking page.
 */
public class SadakApp extends Application {

    private static final Logger log = Logger.getLogger(SadakApp.class.getName());

    private static AppContext ctx;
    private static Shell shell;
    private static Stage stage;
    private static Scene scene;

    public static void main(String[] args) {
        launch(args);
    }

    public static AppContext ctx() {
        return ctx;
    }

    public static Shell shell() {
        return shell;
    }

    @Override
    public void init() {
        configureLogging();
        Fonts.load();
    }

    @Override
    public void start(Stage primary) {
        stage = primary;
        Label status = Ui.label("Starting", "muted");
        ProgressBar bar = new ProgressBar();
        bar.setPrefWidth(280);
        VBox splash = new VBox(16, Brand.mark(52, "Sadak", "Fleet operations control tower"), bar, status);
        splash.setAlignment(Pos.CENTER);
        splash.getStyleClass().add("login-sheet");
        splash.setMaxSize(440, 260);
        StackPane root = new StackPane(splash);
        root.setStyle("-fx-background-color: #e6e9d6;");
        scene = new Scene(root, 1440, 900);
        scene.getStylesheets().add(SadakApp.class.getResource("/com/sadak/desktop/ui/theme.css").toExternalForm());
        addFontRules();
        primary.setTitle("Sadak · Fleet operations");
        primary.getIcons().add(windowIcon());
        primary.setMinWidth(1100);
        primary.setMinHeight(720);
        primary.setScene(scene);
        primary.show();
        Tour.startIfAsked(scene);

        Thread boot = new Thread(() -> {
            try {
                AppConfig config = AppConfig.load();
                say(status, "Connecting to MySQL");
                if (!DockerDatabase.ensureRunning(config, s -> say(status, s))) {
                    throw new IllegalStateException("MySQL is not answering at " + config.get("db.url").replaceAll("\\?.*", "")
                        + ". Start Docker Desktop (container sadak-mysql) and open Sadak again.");
                }
                Db.init(config);
                ctx = new AppContext(config);
                ctx.prepare(s -> say(status, s));
                ctx.startJobs();
                Platform.runLater(SadakApp::showLogin);
            } catch (Exception e) {
                log.log(Level.SEVERE, "Start-up failed", e);
                Platform.runLater(() -> {
                    bar.setVisible(false);
                    status.setText(e.getMessage());
                    status.setWrapText(true);
                    status.getStyleClass().add("text-road");
                });
            }
        }, "sadak-boot");
        boot.setDaemon(true);
        boot.start();
    }

    @Override
    public void stop() {
        if (ctx != null) {
            ctx.shutdown();
        }
    }

    private static void say(Label status, String text) {
        Platform.runLater(() -> status.setText(text));
    }

    // ---------------------------------------------------------------- switching views

    /** The driver's phone or the tracking page, which run without the staff shell. */
    private static com.sadak.desktop.ui.Screen standalone;

    private static void showStandalone(com.sadak.desktop.ui.Screen s) {
        if (standalone != null) {
            standalone.dispose();
        }
        standalone = s;
        setRoot(s.build());
    }

    public static void showLogin() {
        if (shell != null) {
            shell.disposeAll();
            shell = null;
        }
        showStandalone(new LoginScreen());
    }

    /** Staff (dispatcher or warehouse desk) get the shell with the top bar. */
    public static void signIn(User user) {
        Session.signIn(user);
        if (user.role == com.sadak.desktop.model.Role.DRIVER) {
            showStandalone(new DriverScreen(user));
            return;
        }
        if (standalone != null) {
            standalone.dispose();
            standalone = null;
        }
        shell = new Shell(user);
        setRoot((Parent) shell.view());
        shell.start();
    }

    public static void track(String trackingNo, String pin) {
        if (shell != null) {
            shell.disposeAll();
            shell = null;
        }
        showStandalone(new TrackScreen(trackingNo, pin));
    }

    public static void signOut() {
        Session.signOut();
        showLogin();
    }

    private static void setRoot(Node node) {
        Parent root = node instanceof Parent p ? p : new StackPane(node);
        scene.setRoot(root);
    }

    private static void addFontRules() {
        try {
            java.nio.file.Path css = Files.createTempFile("sadak-fonts", ".css");
            Files.writeString(css, Fonts.css());
            css.toFile().deleteOnExit();
            scene.getStylesheets().add(css.toUri().toString());
        } catch (IOException e) {
            log.warning("Font rules not applied: " + e.getMessage());
        }
    }

    /** The favicon of the web edition: a red ੜ on paper. */
    private static WritableImage windowIcon() {
        Text t = new Text("ੜ");
        t.setFont(Font.font(Fonts.mark, FontWeight.EXTRA_BOLD, 52));
        t.setFill(Theme.ROAD);
        StackPane p = new StackPane(t);
        p.setStyle("-fx-background-color: #fbfbf6;");
        p.setPrefSize(64, 64);
        new Scene(p);
        p.applyCss();
        p.layout();
        SnapshotParameters params = new SnapshotParameters();
        params.setFill(Color.web("#fbfbf6"));
        return p.snapshot(params, null);
    }

    /** java.util.logging to the console and to ~/.sadak/sadak.log. */
    private static void configureLogging() {
        try {
            Files.createDirectories(AppConfig.HOME);
            FileHandler file = new FileHandler(AppConfig.HOME.resolve("sadak.log").toString(), 2_000_000, 3, true);
            file.setFormatter(new SimpleFormatter());
            file.setLevel(Level.INFO);
            Logger.getLogger("").addHandler(file);
            Logger.getLogger("com.sadak").setLevel(Level.INFO);
        } catch (IOException e) {
            log.warning("Logging to file is off: " + e.getMessage());
        }
    }
}
