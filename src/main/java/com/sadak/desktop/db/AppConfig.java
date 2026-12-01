package com.sadak.desktop.db;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * Application settings from a .properties file.
 * The defaults ship inside the jar; on first run they are copied to {@code ~/.sadak/sadak.properties},
 * where they can be edited (database address, user, routing server).
 */
public final class AppConfig {

    private static final Logger log = Logger.getLogger(AppConfig.class.getName());
    public static final Path HOME = Path.of(System.getProperty("user.home"), ".sadak");
    private static final Path FILE = HOME.resolve("sadak.properties");

    private final Properties props = new Properties();

    private AppConfig() {
    }

    public static AppConfig load() {
        AppConfig config = new AppConfig();
        try (InputStream defaults = AppConfig.class.getResourceAsStream("/com/sadak/desktop/sadak.properties")) {
            if (defaults == null) {
                throw new IllegalStateException("Default sadak.properties is missing from the application");
            }
            config.props.load(new java.io.InputStreamReader(defaults, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the default settings", e);
        }
        try {
            Files.createDirectories(HOME);
            if (Files.exists(FILE)) {
                try (Reader reader = Files.newBufferedReader(FILE, StandardCharsets.UTF_8)) {
                    Properties user = new Properties();
                    user.load(reader);
                    config.props.putAll(user);
                }
                log.info("Settings read from " + FILE);
            } else {
                try (Writer writer = Files.newBufferedWriter(FILE, StandardCharsets.UTF_8)) {
                    config.props.store(writer, "Sadak settings. Edit and restart the app to apply.");
                }
                log.info("Default settings written to " + FILE);
            }
        } catch (IOException e) {
            log.warning("Could not use " + FILE + ": " + e.getMessage() + " (using built-in defaults)");
        }
        return config;
    }

    /** A setting; a JVM option {@code -Dsadak.<key>=...} overrides the file (the tests use it to pick their own database). */
    public String get(String key) {
        String value = System.getProperty("sadak." + key, props.getProperty(key));
        if (value == null) {
            throw new IllegalStateException("Missing setting " + key);
        }
        return value.trim();
    }

    public int getInt(String key) {
        return Integer.parseInt(get(key));
    }

    public double getDouble(String key) {
        return Double.parseDouble(get(key));
    }
}
