package com.watchtower.admin.application;

import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.common.IdempotencyService;
import com.watchtower.admin.common.NotFoundException;
import com.watchtower.admin.common.SshCredentialCipher;
import com.watchtower.admin.health.ApplicationHealthConfigRepository;
import com.watchtower.admin.notification.Notifier;
import com.watchtower.admin.security.AccessGuard;
import com.watchtower.admin.ssh.SshConnection;
import com.watchtower.admin.status.StatusConfirmationTimeoutException;
import com.watchtower.admin.status.StatusPollingOrchestrator;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

/**
 * Starts or stops one application. The caller has already checked permission and holds the
 * application's lock.
 *
 * <ol>
 *   <li>Refuse if health monitoring is off, or the request key was used before.
 *   <li>Remember who asked, so that the change that follows is credited to them.
 *   <li>Run the script over SSH, with the scheduled health check paused. If the script fails, forget who
 *       asked, audit the failure and answer 502.
 *   <li>Ask the health check until it shows the new state. If it does not in time, audit the failure and
 *       throw; the change may still arrive, so who asked is still remembered.
 *   <li>Audit the success, then send the alerts.
 * </ol>
 *
 * <p>The script alone never sets online or offline: only the health check does.
 */
final class StartStopFlow {

    private static final Logger log = LoggerFactory.getLogger(StartStopFlow.class);

    private static final int SCRIPT_TIMEOUT_MS = 120_000;
    private static final long CONFIRMATION_POLL_INTERVAL_MS = 1_000;

    private final SshCredentialCipher cipher;
    private final IdempotencyService idempotencyService;
    private final SshConnection sshConnection;
    private final AuditWriter auditWriter;
    private final StatusPollingOrchestrator statusPolling;
    private final List<Notifier> notifiers;
    private final AccessGuard accessGuard;
    private final ApplicationRepository applicationRepository;
    private final ApplicationHealthConfigRepository healthConfigRepository;

    StartStopFlow(
            SshCredentialCipher cipher,
            IdempotencyService idempotencyService,
            SshConnection sshConnection,
            AuditWriter auditWriter,
            StatusPollingOrchestrator statusPolling,
            List<Notifier> notifiers,
            AccessGuard accessGuard,
            ApplicationRepository applicationRepository,
            ApplicationHealthConfigRepository healthConfigRepository) {
        this.cipher = cipher;
        this.idempotencyService = idempotencyService;
        this.sshConnection = sshConnection;
        this.auditWriter = auditWriter;
        this.statusPolling = statusPolling;
        this.notifiers = notifiers;
        this.accessGuard = accessGuard;
        this.applicationRepository = applicationRepository;
        this.healthConfigRepository = healthConfigRepository;
    }

    ResponseEntity<Map<String, Object>> run(
            StartStopAction action, Long id, String idempotencyKey, HttpServletRequest httpRequest) {
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        requireHealthMonitoring(id);
        idempotencyService.checkAndStore(
                idempotencyKey, accessGuard.currentCaller().userId(), id);

        // getHostAddress(), not toString(): toString() would give "/10.0.0.5" and SSH would fail.
        String host = app.getServerIp().getHostAddress();

        rememberWhoAsked(action, id);
        if (!runScript(action, app, host, id)) {
            statusPolling.clearExpectedAction(id);
            auditFailure(action, id, "SSH_COMMAND_FAILED", httpRequest);
            Map<String, Object> body = new HashMap<>();
            body.put("code", "SSH_COMMAND_FAILED");
            return ResponseEntity.status(502).body(body);
        }

        if (!waitForConfirmedStatus(id, action)) {
            statusPolling.awaitLateResult(id);
            auditFailure(action, id, "STATUS_CONFIRMATION_TIMEOUT", httpRequest);
            throw new StatusConfirmationTimeoutException(id, action.endsOnline);
        }
        statusPolling.clearExpectedAction(id);

        Map<String, Object> body = new HashMap<>();
        body.put("online", action.endsOnline);
        auditSuccess(action, id, httpRequest);
        sendAlerts(action, id);
        return ResponseEntity.ok(body);
    }

    private void requireHealthMonitoring(Long id) {
        if (!healthConfigRepository.existsByApplicationIdAndEnabledTrue(id)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Set up health monitoring for this application before starting or stopping it.");
        }
    }

    private void rememberWhoAsked(StartStopAction action, Long id) {
        try {
            AccessGuard.Caller caller = accessGuard.currentCaller();
            statusPolling.expectAction(id, caller.username(), caller.role().name(), action.endsOnline);
        } catch (Exception e) {
            log.warn(
                    "Could not resolve actor for {} of application id={}", action.word.toLowerCase(Locale.ROOT), id, e);
        }
    }

    /** True if the script ran and exited with 0. The scheduled health check is paused while it runs. */
    private boolean runScript(StartStopAction action, Application app, String host, Long id) {
        String user = app.getSshUsername();
        String encryptedPassword = app.getSshPasswordEnc();
        String fingerprint = app.getSshHostKeyFingerprint();
        String script = action.scriptOf(app);

        statusPolling.pauseFor(id);
        try {
            String password = cipher.decrypt(encryptedPassword);
            com.jcraft.jsch.Session session =
                    sshConnection.connect(host, app.getSshPort(), user, password, fingerprint);
            ScriptCommand.Run run = ScriptCommand.build(app.getScriptType(), script);
            SshConnection.SshResult result = run.stdin() == null
                    ? sshConnection.runScriptWithTimeout(session, run.command(), SCRIPT_TIMEOUT_MS)
                    : sshConnection.runScriptWithTimeout(session, run.command(), run.stdin(), SCRIPT_TIMEOUT_MS);
            if (result.exitCode != 0) {
                log.warn("{} script exited non-zero for application id={}", action.word, id);
            }
            return result.exitCode == 0;
        } catch (Exception e) {
            log.error("Failed to run {} script for application id={}", action.word.toLowerCase(Locale.ROOT), id, e);
            return false;
        } finally {
            statusPolling.resumeFor(id);
        }
    }

    private boolean waitForConfirmedStatus(Long id, StartStopAction action) {
        long deadline = System.currentTimeMillis() + action.confirmationTimeoutMs;
        boolean observed = statusPolling.checkNow(id);
        while (observed != action.endsOnline && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(CONFIRMATION_POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            observed = statusPolling.checkNow(id);
        }
        return observed == action.endsOnline;
    }

    private void auditSuccess(StartStopAction action, Long id, HttpServletRequest httpRequest) {
        try {
            write(action, id, Map.of(), "SUCCESS", httpRequest);
        } catch (Exception e) {
            log.warn("Audit write failed for {} (id={})", action.auditAction, id, e);
        }
    }

    // A failed start or stop is still an attempt by a real person, so it is audited too.
    // Best-effort: an audit problem must not replace the error the caller gets.
    private void auditFailure(StartStopAction action, Long id, String reason, HttpServletRequest httpRequest) {
        try {
            write(action, id, Map.of("reason", reason), "FAILURE", httpRequest);
        } catch (Exception e) {
            log.warn("Audit write failed for failed {} (id={})", action.auditAction, id, e);
        }
    }

    private void write(
            StartStopAction action, Long id, Map<String, Object> detail, String result, HttpServletRequest request) {
        AccessGuard.Caller caller = accessGuard.currentCaller();
        auditWriter.write(
                action.auditAction, caller.username(), caller.role().name(), id, null, null, detail, result, request);
    }

    // Nothing here may change the outcome: the action succeeded and its audit write was already
    // attempted. A mail failure has its own message, so that it does not read as a failed audit write.
    private void sendAlerts(StartStopAction action, Long id) {
        if (notifiers.isEmpty()) {
            return;
        }
        try {
            AccessGuard.Caller caller = accessGuard.currentCaller();
            applicationRepository.findNameById(id).ifPresent(appName -> {
                for (Notifier notifier : notifiers) {
                    try {
                        notifier.notifyLifecycleEvent(
                                id,
                                appName,
                                action.alert,
                                caller.username(),
                                caller.role().name(),
                                null);
                    } catch (Exception e) {
                        log.warn(
                                "Notification dispatch failed ({}) for application id={}",
                                notifier.getClass().getSimpleName(),
                                id,
                                e);
                    }
                }
            });
        } catch (Exception e) {
            log.warn("Notification dispatch failed for application id={}", id, e);
        }
    }
}
