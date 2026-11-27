package com.sadak.desktop.service;

import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.dao.UserDao;
import com.sadak.desktop.model.RiskBand;
import com.sadak.desktop.model.Role;
import com.sadak.desktop.model.User;

/** Stores a notification for every user with a role, and raises a toast on screen after commit. */
public class NotificationService {

    private final LogDao log;
    private final UserDao users;
    private final SimClock clock;

    public NotificationService(LogDao log, UserDao users, SimClock clock) {
        this.log = log;
        this.users = users;
        this.clock = clock;
    }

    public void notifyRole(Role role, RiskBand severity, String title, String body, String link) {
        for (User u : users.withRole(role)) {
            log.notify(u.id, severity, title, body, link, clock.now());
        }
        Events.publish(new Events.Notified(severity.name(), title, body));
    }
}
