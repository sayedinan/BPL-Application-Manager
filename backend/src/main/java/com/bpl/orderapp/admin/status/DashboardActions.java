package com.bpl.orderapp.admin.status;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers who pressed Start or Stop in the dashboard, so the change that follows is not reported as
 * having happened outside it.
 *
 * <p>A request is remembered from before its script runs, because the change is noticed after the
 * script ends. If the change is confirmed in time, the controller {@link #clear}s it. If the controller
 * gives up waiting, it calls {@link #awaitLateResult}, and a matching change in the next 5 minutes still
 * counts as caused from the dashboard.
 *
 * <p>Memory only: a restart forgets it.
 */
final class DashboardActions {

    /** How long after giving up a matching change still counts as that start or stop. */
    private static final Duration LATE_RESULT_WINDOW = Duration.ofMinutes(5);

    /** {@code lateUntil} is null until the controller has given up waiting. */
    private record PendingAction(String username, String role, boolean expectedOnline, Instant lateUntil) {}

    /** Where a change came from. */
    enum Source {
        /** A start or stop that is still being waited for; the controller audits it. */
        DASHBOARD,
        /** A start or stop whose result arrived after the controller gave up. */
        DASHBOARD_DELAYED,
        /** Anything else: a crash, a reboot, someone using a terminal. */
        OUTSIDE
    }

    /** @param requestedBy who asked, only for {@link Source#DASHBOARD_DELAYED}, otherwise null */
    record Cause(Source source, String requestedBy) {}

    private final ConcurrentHashMap<Long, PendingAction> pendingActions = new ConcurrentHashMap<>();

    void expect(Long applicationId, String username, String role, boolean expectedOnline) {
        pendingActions.put(applicationId, new PendingAction(username, role, expectedOnline, null));
    }

    /** Does nothing if no request is remembered for the application. */
    void awaitLateResult(Long applicationId, Instant now) {
        pendingActions.computeIfPresent(
                applicationId,
                (id, p) -> new PendingAction(p.username(), p.role(), p.expectedOnline(), now.plus(LATE_RESULT_WINDOW)));
    }

    void clear(Long applicationId) {
        pendingActions.remove(applicationId);
    }

    /**
     * Says what caused a change to {@code observedOnline}. A delayed result is used up by this call, and
     * a request whose waiting time has passed is forgotten.
     */
    Cause explain(Long applicationId, boolean observedOnline, Instant now) {
        PendingAction pending = pendingActions.get(applicationId);
        if (pending != null && pending.lateUntil() != null && now.isAfter(pending.lateUntil())) {
            pendingActions.remove(applicationId, pending);
            pending = null;
        }
        if (pending == null || pending.expectedOnline() != observedOnline) {
            return new Cause(Source.OUTSIDE, null);
        }
        if (pending.lateUntil() == null) {
            return new Cause(Source.DASHBOARD, null);
        }
        pendingActions.remove(applicationId, pending);
        return new Cause(Source.DASHBOARD_DELAYED, pending.username());
    }
}
