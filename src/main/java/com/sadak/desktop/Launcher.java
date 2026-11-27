package com.sadak.desktop;

/**
 * Plain entry point. JavaFX refuses to start an Application subclass directly from the class path,
 * so the jar's main class is this one, which hands over to {@link SadakApp}.
 */
public final class Launcher {

    private Launcher() {
    }

    public static void main(String[] args) {
        SadakApp.main(args);
    }
}
