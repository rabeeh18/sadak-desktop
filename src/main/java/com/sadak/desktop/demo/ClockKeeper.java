package com.sadak.desktop.demo;

import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.service.SettingsService;

import java.time.Instant;
import java.util.logging.Logger;

/** Saves the simulated time, speed and pause state, and restores them when the app starts again. */
public class ClockKeeper {

    private static final Logger log = Logger.getLogger(ClockKeeper.class.getName());

    private final SimClock clock;
    private final SettingsService settings;
    private volatile boolean restored;

    public ClockKeeper(SimClock clock, SettingsService settings) {
        this.clock = clock;
        this.settings = settings;
    }

    public void restore() {
        settings.reload();
        String saved = settings.get("sim.clock");
        Instant savedAt = saved.isBlank() ? null : Instant.parse(saved);
        clock.restore(savedAt, settings.getDouble("sim.speed"), settings.getBoolean("sim.paused"));
        restored = true;
        log.info("Clock at " + clock.now() + " (speed " + clock.speed() + "x" + (clock.paused() ? ", paused" : "") + ")");
    }

    public void save() {
        if (restored) {
            settings.writeInternal("sim.clock", clock.now().toString());
        }
    }

    public void saveControls() {
        settings.writeInternal("sim.speed", String.valueOf(clock.speed()));
        settings.writeInternal("sim.paused", String.valueOf(clock.paused()));
        save();
    }
}
