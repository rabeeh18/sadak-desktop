package com.sadak.desktop.db;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * Starts the MySQL container when the database does not answer: Docker Desktop first if needed, then
 * {@code docker start sadak-mysql}. Lets the app be opened with a double click.
 */
public final class DockerDatabase {

    private static final Logger log = Logger.getLogger(DockerDatabase.class.getName());

    private DockerDatabase() {
    }

    /** Waits until the database answers; returns false after about two minutes. */
    public static boolean ensureRunning(AppConfig config, java.util.function.Consumer<String> progress) {
        if (Db.ping(config)) {
            return true;
        }
        String container = config.get("db.docker-container");
        if (!run(List.of("docker", "info"), 20)) {
            Path desktop = Path.of(System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files"), "Docker", "Docker", "Docker Desktop.exe");
            if (Files.exists(desktop)) {
                progress.accept("Starting Docker Desktop");
                try {
                    new ProcessBuilder(desktop.toString()).start();
                } catch (IOException e) {
                    log.warning("Could not start Docker Desktop: " + e.getMessage());
                }
                for (int i = 0; i < 40 && !run(List.of("docker", "info"), 10); i++) {
                    sleep(3000);
                }
            }
        }
        progress.accept("Starting the database (" + container + ")");
        run(List.of("docker", "start", container), 60);
        for (int i = 0; i < 40; i++) {
            if (Db.ping(config)) {
                return true;
            }
            sleep(1500);
        }
        return false;
    }

    private static boolean run(List<String> command, int timeoutSeconds) {
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            p.getInputStream().transferTo(java.io.OutputStream.nullOutputStream());
            return p.waitFor(timeoutSeconds, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
