package com.bpl.orderapp.admin.status;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stops a "flapping" application (one that keeps switching between online and offline) from sending an
 * alert for every switch.
 *
 * <p>The third change within 2 minutes starts the silence. Alerts resume with the first change that
 * comes at least 60 seconds after the one before it and is not itself the third within 2 minutes; that
 * alert carries a note. Only alerts are affected: the audit log still records every change. Used for
 * the alerts about changes made outside the dashboard, including the one sent when a maintenance
 * window closes.
 *
 * <p>Memory only, so it starts empty after a restart.
 */
final class FlapDetector {

    private static final Logger log = LoggerFactory.getLogger(FlapDetector.class);

    private static final int FLAP_TRANSITION_THRESHOLD = 3;
    private static final Duration FLAP_WINDOW = Duration.ofMinutes(2);
    private static final Duration FLAP_QUIET_PERIOD = Duration.ofSeconds(60);

    private static final String SETTLED_NOTE = "(This application was flapping between online/offline states recently "
            + "— this reflects its current, now-stabilized state. See the Audit Log for the "
            + "full transition history during that period.)";

    private final Map<Long, Deque<Instant>> transitionHistory = new ConcurrentHashMap<>();
    private final Set<Long> currentlyFlapping = ConcurrentHashMap.newKeySet();

    /**
     * @param alert whether to send an alert for this change
     * @param note extra text for the alert, or {@code null}
     */
    record Verdict(boolean alert, String note) {
        private static final Verdict SILENT = new Verdict(false, null);
    }

    /** Counts one change of this application, which happened at {@code now}, and says what to do. */
    // One at a time: the maintenance thread and a health-check thread can both count changes of one application.
    synchronized Verdict record(Long applicationId, Instant now) {
        Deque<Instant> history = transitionHistory.computeIfAbsent(applicationId, k -> new ArrayDeque<>());
        boolean wasFlapping = currentlyFlapping.contains(applicationId);
        Instant previousTransition = history.peekLast();

        history.addLast(now);
        while (!history.isEmpty() && Duration.between(history.peekFirst(), now).compareTo(FLAP_WINDOW) > 0) {
            history.pollFirst();
        }

        if (history.size() >= FLAP_TRANSITION_THRESHOLD) {
            currentlyFlapping.add(applicationId);
            log.warn(
                    "Application id={} is flapping ({} transitions in the last {}) — suppressing email (audit log still records this transition)",
                    applicationId,
                    history.size(),
                    FLAP_WINDOW);
            return Verdict.SILENT;
        }

        if (!wasFlapping) {
            return new Verdict(true, null);
        }
        boolean stabilized = previousTransition != null
                && Duration.between(previousTransition, now).compareTo(FLAP_QUIET_PERIOD) >= 0;
        if (!stabilized) {
            return Verdict.SILENT; // fewer than 3 in the window right now, but still the same burst
        }
        currentlyFlapping.remove(applicationId);
        return new Verdict(true, SETTLED_NOTE);
    }
}
