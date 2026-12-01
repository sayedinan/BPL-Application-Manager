package com.bpl.orderapp.admin.application;

import com.bpl.orderapp.admin.notification.LifecycleEventType;

/** What differs between starting and stopping an application. */
enum StartStopAction {
    // Shutting down is usually quicker and more predictable than starting, so it is given less time.
    START("Start", true, 60_000, "START_APPLICATION", LifecycleEventType.STARTED_VIA_DASHBOARD),
    STOP("Stop", false, 15_000, "STOP_APPLICATION", LifecycleEventType.STOPPED_VIA_DASHBOARD);

    /** For log messages. */
    final String word;

    /** The state the application should end up in. */
    final boolean endsOnline;

    /** How long to wait for the health check to show that state. */
    final long confirmationTimeoutMs;

    final String auditAction;
    final LifecycleEventType alert;

    StartStopAction(
            String word, boolean endsOnline, long confirmationTimeoutMs, String auditAction, LifecycleEventType alert) {
        this.word = word;
        this.endsOnline = endsOnline;
        this.confirmationTimeoutMs = confirmationTimeoutMs;
        this.auditAction = auditAction;
        this.alert = alert;
    }

    String scriptOf(Application app) {
        return this == START ? app.getStartScript() : app.getStopScript();
    }
}
