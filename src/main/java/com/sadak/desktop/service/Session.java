package com.sadak.desktop.service;

import com.sadak.desktop.model.User;

/**
 * Who is using the app. Background jobs (simulation, monitoring) act as "system"; actions taken on the
 * JavaFX thread are recorded under the signed-in user's name.
 */
public final class Session {

    public static final String SYSTEM = "system";

    private static volatile User current;
    private static final ThreadLocal<Boolean> SYSTEM_THREAD = ThreadLocal.withInitial(() -> false);

    private Session() {
    }

    public static void signIn(User user) {
        current = user;
    }

    public static void signOut() {
        current = null;
    }

    public static User user() {
        return current;
    }

    /** Marks the calling background thread as acting for the system. */
    public static void markSystemThread() {
        SYSTEM_THREAD.set(true);
    }

    public static String username() {
        User u = current;
        return SYSTEM_THREAD.get() || u == null ? SYSTEM : u.username;
    }
}
