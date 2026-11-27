package com.sadak.desktop.ui;

import com.sadak.desktop.AppContext;
import com.sadak.desktop.SadakApp;
import com.sadak.desktop.service.Events;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * One screen of the app. Event subscriptions and timers made through {@link #on} and {@link #every} are
 * removed automatically when the user leaves the screen.
 */
public abstract class Screen {

    private final List<Runnable> cleanups = new ArrayList<>();

    protected final AppContext app = SadakApp.ctx();

    /** Builds the screen's content. Called once, on the JavaFX thread. */
    public abstract Node build();

    /** Which navigation item is current: "tower", "trips", ... */
    public String navKey() {
        return "";
    }

    public final void dispose() {
        cleanups.forEach(Runnable::run);
        cleanups.clear();
    }

    /** Reacts to a background event on the JavaFX thread; bursts of the same event are merged into one. */
    protected <E> void on(Class<E> type, Consumer<E> action) {
        AtomicBoolean pending = new AtomicBoolean();
        cleanups.add(Events.on(type, e -> {
            if (pending.compareAndSet(false, true)) {
                Platform.runLater(() -> {
                    pending.set(false);
                    action.accept(e);
                });
            }
        }));
    }

    /** Like {@link #on}, but filters on the background thread first and delivers every event that passes. */
    protected <E> void onEach(Class<E> type, java.util.function.Predicate<E> filter, Consumer<E> action) {
        AtomicBoolean pending = new AtomicBoolean();
        cleanups.add(Events.on(type, e -> {
            if (filter.test(e) && pending.compareAndSet(false, true)) {
                Platform.runLater(() -> {
                    pending.set(false);
                    action.accept(e);
                });
            }
        }));
    }

    protected void every(double seconds, Runnable action) {
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(seconds), e -> action.run()));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        cleanups.add(t::stop);
    }

    protected void onDispose(Runnable r) {
        cleanups.add(r);
    }

    protected Shell shell() {
        return SadakApp.shell();
    }

    protected void go(Screen next) {
        shell().go(next);
    }

    protected void back() {
        shell().back();
    }
}
