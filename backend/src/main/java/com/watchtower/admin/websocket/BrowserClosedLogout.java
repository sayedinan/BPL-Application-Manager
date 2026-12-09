package com.watchtower.admin.websocket;

import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.security.SessionConfig;
import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.session.FindByIndexNameSessionRepository;

/**
 * Notices that someone closed the browser without signing out.
 *
 * <p>When a user's last live connection drops, this waits 120 seconds, long enough for a page refresh or
 * a short network drop. If the user has not reconnected, it audits a LOGOUT dated at the moment of the
 * drop and deletes the sessions left behind. A reconnect cancels the wait, so it always counts from the
 * latest drop.
 *
 * <p>Kept: "remember me" sessions, which are meant to outlive the browser (they end by sign-out, after
 * 30 idle days, at the 90-day limit that applies to every session, or when the password, the name or
 * the role changes), expired sessions, and sessions used after the drop, because that browser is
 * evidently still there. Memory only: a restart forgets pending checks.
 */
final class BrowserClosedLogout {

    private static final Logger log = LoggerFactory.getLogger(BrowserClosedLogout.class);

    private static final long CLOSE_GRACE_SECONDS = 120;

    private final FindByIndexNameSessionRepository<?> sessionRepository;
    private final UserRepository userRepository;
    private final AuditWriter auditWriter;
    private final Predicate<String> isConnected;

    private final ScheduledExecutorService closeScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ws-close-detector");
        t.setDaemon(true);
        return t;
    });

    /** The one pending check per username. */
    private final ConcurrentHashMap<String, ScheduledFuture<?>> pendingCloseChecks = new ConcurrentHashMap<>();

    /** @param isConnected whether the user has any live connection open at this moment */
    BrowserClosedLogout(
            FindByIndexNameSessionRepository<?> sessionRepository,
            UserRepository userRepository,
            AuditWriter auditWriter,
            Predicate<String> isConnected) {
        this.sessionRepository = sessionRepository;
        this.userRepository = userRepository;
        this.auditWriter = auditWriter;
        this.isConnected = isConnected;
    }

    /** Call when the user's last live connection drops. */
    void lastConnectionDropped(String username, Instant disconnectedAt) {
        reconnected(username);
        pendingCloseChecks.put(
                username,
                closeScheduler.schedule(
                        () -> {
                            try {
                                recordBrowserClosed(username, disconnectedAt);
                            } catch (Exception e) {
                                log.warn("Browser-closed check failed for '{}'", username, e);
                            }
                        },
                        CLOSE_GRACE_SECONDS,
                        TimeUnit.SECONDS));
    }

    /** Call when the user opens a connection: cancels a pending check. */
    void reconnected(String username) {
        var pending = pendingCloseChecks.remove(username);
        if (pending != null) pending.cancel(false);
    }

    /** What happens when the wait is over. */
    void recordBrowserClosed(String username, Instant disconnectedAt) {
        if (isConnected.test(username)) return; // reconnected or another tab open
        List<String> closableIds = new ArrayList<>();
        for (var entry : sessionRepository.findByPrincipalName(username).entrySet()) {
            var session = entry.getValue();
            if (session.isExpired()) continue;
            if (Boolean.TRUE.equals(session.getAttribute(SessionConfig.REMEMBER_ME_SESSION_ATTR))) continue;
            // Requests since the drop mean that browser is still there.
            Instant lastUsed = session.getLastAccessedTime();
            if (lastUsed != null && lastUsed.isAfter(disconnectedAt)) continue;
            closableIds.add(entry.getKey());
        }
        if (closableIds.isEmpty()) return; // already logged out / expired / remember-me only
        String role = userRepository.findByUsername(username).map(User::getRole).orElse("UNKNOWN");
        auditWriter.writeAt(disconnectedAt, "LOGOUT", username, role, Map.of("reason", "BROWSER_CLOSED"), "SUCCESS");
        closableIds.forEach(sessionRepository::deleteById);
        log.info(
                "Browser closed detected for '{}' at {}; LOGOUT audited, orphaned session removed",
                username,
                disconnectedAt);
    }
}
