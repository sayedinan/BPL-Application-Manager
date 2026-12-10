package com.watchtower.admin.audit;

import com.watchtower.admin.application.ApplicationRepository;
import com.watchtower.admin.ratelimit.ClientAddress;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes audit rows. Every write is REQUIRES_NEW (a separate transaction), and the
 * database is SQLite, which has a single writer.
 *
 * <p>RULE: never call this from inside an open write transaction. The caller's
 * transaction holds the write lock, the audit insert waits for it on another
 * connection, and fails with SQLITE_BUSY after busy_timeout. Do the database work in
 * a {@code @Transactional} service method, let it return (commit and release its
 * connection), then audit from the caller. See UserUpdateService / UserController
 * and AuditTransactionHazardTest.
 */
public class AuditWriter {

    private static final Logger log = LoggerFactory.getLogger(AuditWriter.class);

    /**
     * Runs an audit write that must not decide the caller's outcome: the action it records
     * has already happened, so a failed write is logged and the caller carries on.
     * Pass the call to {@link #write} as a lambda, so it still goes through the transaction proxy.
     */
    public static void bestEffort(String what, Runnable write) {
        try {
            write.run();
        } catch (RuntimeException e) {
            log.warn("Audit write failed for {}", what, e);
        }
    }

    private final AuditLogRepository auditLogRepository;
    private final ApplicationRepository applicationRepository;
    private final ClientAddress clientAddress;
    private final ApplicationEventPublisher events;

    public AuditWriter(
            AuditLogRepository auditLogRepository,
            ApplicationRepository applicationRepository,
            ClientAddress clientAddress,
            ApplicationEventPublisher events) {
        this.auditLogRepository = auditLogRepository;
        this.applicationRepository = applicationRepository;
        this.clientAddress = clientAddress;
        this.events = events;
    }

    /**
     * A safety net, not a guarantee. Only these exact keys, and only at the top level of {@code detail},
     * are removed. A secret under any other name, or inside a nested map or list, IS stored, and audit
     * entries cannot be deleted. Never put a secret into {@code detail}.
     */
    private static final Set<String> SECRET_KEYS =
            Set.of("ssh_password_enc", "temporaryPassword", "password_hash", "password");

    /**
     * Allowed audit_logs.action_type values. There is no DB CHECK on this column
     * (SQLite cannot change a CHECK without rebuilding the table), so this set is
     * the guard. Adding an action means adding it here.
     */
    static final Set<String> ALLOWED_ACTIONS = Set.of(
            "START_APPLICATION",
            "STOP_APPLICATION",
            "CREATE_APPLICATION",
            "UPDATE_APPLICATION",
            "DELETE_APPLICATION",
            "ASSIGN_APPLICATION",
            "CREATE_USER",
            "CREATE_ADMIN",
            "UPDATE_USER",
            "DELETE_USER",
            "RESET_PASSWORD",
            "CHANGE_PASSWORD",
            "PASSWORD_RESET_REQUEST",
            "PASSWORD_RESET",
            "LOGIN",
            "LOGOUT",
            "SHELLCHECK_UNAVAILABLE",
            "APPLICATION_ONLINE",
            "APPLICATION_OFFLINE",
            "TEST_CONNECTION");

    /**
     * For events with no web request, so no source address is stored. When there is a request, use the
     * version that takes it.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(
            String actionType,
            String actorUsername,
            String actorRole,
            Long targetAppId,
            String targetAppName,
            UUID targetUserId,
            Map<String, Object> detail,
            String result) {
        insert(
                Instant.now(),
                actionType,
                actorUsername,
                actorRole,
                targetAppId,
                targetAppName,
                targetUserId,
                detail,
                result,
                null);
    }

    /** For work done after the request has gone: the caller read the address from the request earlier. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void writeWithAddress(
            String actionType,
            String actorUsername,
            String actorRole,
            Long targetAppId,
            String targetAppName,
            UUID targetUserId,
            Map<String, Object> detail,
            String result,
            String sourceIp) {
        insert(
                Instant.now(),
                actionType,
                actorUsername,
                actorRole,
                targetAppId,
                targetAppName,
                targetUserId,
                detail,
                result,
                sourceIp);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(
            String actionType,
            String actorUsername,
            String actorRole,
            Long targetAppId,
            String targetAppName,
            UUID targetUserId,
            Map<String, Object> detail,
            String result,
            HttpServletRequest request) {
        insert(
                Instant.now(),
                actionType,
                actorUsername,
                actorRole,
                targetAppId,
                targetAppName,
                targetUserId,
                detail,
                result,
                extractSourceIp(request));
    }

    /** Writes an audit row with an explicit event time (used when the event is detected after the fact, e.g. browser closed). source_ip = NULL. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void writeAt(
            Instant when,
            String actionType,
            String actorUsername,
            String actorRole,
            Map<String, Object> detail,
            String result) {
        insert(when, actionType, actorUsername, actorRole, null, null, null, detail, result, null);
    }

    private void insert(
            Instant when,
            String actionType,
            String actorUsername,
            String actorRole,
            Long targetAppId,
            String targetAppName,
            UUID targetUserId,
            Map<String, Object> detail,
            String result,
            String sourceIp) {
        if (!ALLOWED_ACTIONS.contains(actionType)) {
            throw new IllegalArgumentException("Unknown audit action type: " + actionType);
        }
        if (targetAppName == null && targetAppId != null) {
            try {
                targetAppName = applicationRepository.findNameById(targetAppId).orElse(null);
            } catch (Exception e) {
                // The entry matters more than the name, so it is written without one.
                log.warn("Could not look up the name of application id={} for an audit entry", targetAppId, e);
            }
        }
        Map<String, Object> safe = detail == null ? new HashMap<>() : new HashMap<>(detail);
        SECRET_KEYS.forEach(safe::remove);
        AuditLog entry = new AuditLog(
                when,
                actorUsername,
                actorRole,
                actionType,
                targetAppId,
                targetAppName,
                targetUserId,
                safe,
                result,
                sourceIp);
        auditLogRepository.save(entry);
        // AuditBroadcaster sends it to live viewers, but only once the transaction has committed.
        events.publishEvent(entry);
    }

    /** The caller's address, decided by {@link ClientAddress}, the same rule rate limiting uses. */
    private String extractSourceIp(HttpServletRequest request) {
        return request == null ? null : clientAddress.of(request);
    }
}
