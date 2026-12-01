package com.sadak.desktop.ui;

import com.google.gson.Gson;
import javafx.concurrent.Worker;
import javafx.scene.layout.StackPane;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import netscape.javascript.JSObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

/**
 * The survey-sheet map of the web edition (Leaflet, OpenStreetMap, the lettered grid and its collar),
 * hosted in a JavaFX {@link WebView}. Java calls the page through {@code window.sadak}; clicks on a truck
 * come back through {@link Bridge#select(Object)}.
 */
public class MapView extends StackPane {

    private static final Gson GSON = new Gson();

    private final WebView web = new WebView();
    private final WebEngine engine = web.getEngine();
    private final List<String> pending = new ArrayList<>();
    private final Bridge bridge = new Bridge();
    private boolean ready;
    private LongConsumer onSelect = id -> { };

    /** Called from JavaScript; must stay strongly referenced, or the WebView forgets it. */
    public class Bridge {
        public void select(Object tripId) {
            if (tripId instanceof Number n) {
                long id = n.longValue();
                javafx.application.Platform.runLater(() -> onSelect.accept(id));
            }
        }

        /** Lets the page write to the app log (tile errors and the like). */
        public void log(Object message) {
            java.util.logging.Logger.getLogger(MapView.class.getName()).info("map: " + message);
        }

        public void picked(Object lat, Object lng) {
            if (lat instanceof Number a && lng instanceof Number b) {
                javafx.application.Platform.runLater(() -> onPick.accept(a.doubleValue(), b.doubleValue()));
            }
        }
    }

    private java.util.function.BiConsumer<Double, Double> onPick = (a, b) -> { };

    /** Clicks on the map set a point (booking a parcel). */
    public void onPick(java.util.function.BiConsumer<Double, Double> action) {
        onPick = action;
        call("pick", null);
    }

    public MapView(boolean compact, boolean interactive) {
        getChildren().add(web);
        web.setContextMenuEnabled(false);
        engine.getLoadWorker().stateProperty().addListener((obs, old, state) -> {
            if (state == Worker.State.SUCCEEDED) {
                JSObject window = (JSObject) engine.executeScript("window");
                window.setMember("javaApp", bridge);
                engine.executeScript("sadak.init(" + GSON.toJson(java.util.Map.of("compact", compact, "interactive", interactive)) + ")");
                ready = true;
                pending.forEach(engine::executeScript);
                pending.clear();
            }
        });
        engine.load(MapView.class.getResource("/com/sadak/desktop/map/map.html").toExternalForm());
        widthProperty().addListener((o, a, b) -> run("sadak.invalidate()"));
        heightProperty().addListener((o, a, b) -> run("sadak.invalidate()"));
    }

    public void onSelect(LongConsumer action) {
        onSelect = action;
    }

    /** Calls {@code window.sadak.<function>(json)} once the page is ready. */
    public void call(String function, Object argument) {
        run("sadak." + function + "(" + (argument == null ? "null" : GSON.toJson(argument)) + ")");
    }

    private void run(String script) {
        if (ready) {
            try {
                engine.executeScript(script);
            } catch (RuntimeException e) {
                // the page may still be loading a library; skip this frame
            }
        } else {
            pending.add(script);
        }
    }
}
