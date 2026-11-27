package com.sadak.desktop.service;

import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.db.Db;

/** Writes the audit log and status history under the current user, inside the caller's transaction. */
public class Audit {

    private final LogDao log;
    private final SimClock clock;

    public Audit(LogDao log, SimClock clock) {
        this.log = log;
        this.clock = clock;
    }

    public void record(String action, String entityType, Object entityId, String summary) {
        Db.tx(() -> log.audit(Session.username(), action, entityType, entityId, summary, clock.now()));
    }

    public void status(String entityType, long entityId, Object from, Object to, String reason) {
        Db.tx(() -> log.history(entityType, entityId, from, to, reason, Session.username(), clock.now()));
    }
}
