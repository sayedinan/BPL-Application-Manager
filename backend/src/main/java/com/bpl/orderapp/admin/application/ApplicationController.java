package com.bpl.orderapp.admin.application;

import com.bpl.orderapp.admin.audit.AuditLogReader;
import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.common.ErrorCode;
import com.bpl.orderapp.admin.common.IdempotencyService;
import com.bpl.orderapp.admin.common.NotFoundException;
import com.bpl.orderapp.admin.common.SshCredentialCipher;
import com.bpl.orderapp.admin.health.ApplicationHealthConfigRepository;
import com.bpl.orderapp.admin.log.ApplicationLogLine;
import com.bpl.orderapp.admin.log.ApplicationLogLineRepository;
import com.bpl.orderapp.admin.log.LogPollingOrchestrator;
import com.bpl.orderapp.admin.security.AccessGuard;
import com.bpl.orderapp.admin.security.Action;
import com.bpl.orderapp.admin.ssh.SshConnection;
import com.bpl.orderapp.admin.status.ApplicationStatusStreak;
import com.bpl.orderapp.admin.status.ApplicationStatusStreakRepository;
import com.bpl.orderapp.admin.status.ApplicationStatusTransition;
import com.bpl.orderapp.admin.status.ApplicationStatusTransitionRepository;
import com.bpl.orderapp.admin.status.StatusConfirmationTimeoutException;
import com.bpl.orderapp.admin.status.StatusPollingOrchestrator;
import com.bpl.orderapp.admin.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Per STATUS-REDESIGN.md: applications.status no longer exists.
 * Online/offline is derived live by {@link StatusPollingOrchestrator},
 * fed by each application's health endpoint. This controller never
 * writes a status value — it only triggers start/stop scripts and
 * waits for the poller to confirm the resulting state.
 */
@RestController
@RequestMapping("/api/v1/applications")
public class ApplicationController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ApplicationController.class);

    // STATUS-REDESIGN.md §3 — different timeouts for start vs stop,
    // since shutdown is generally faster/more deterministic than boot.
    private static final long START_CONFIRMATION_TIMEOUT_MS = 60_000;
    private static final long STOP_CONFIRMATION_TIMEOUT_MS = 15_000;
    private static final long CONFIRMATION_POLL_INTERVAL_MS = 1_000;
    /** Matches the column length for application names and SSH usernames. */
    private static final int MAX_NAME_LENGTH = 64;

    private final AuditLogReader auditLogReader;
    // Injected by Spring; the default only serves a controller built by hand.
    @org.springframework.beans.factory.annotation.Autowired
    private ShellCheckValidator shellCheck = new ShellCheckValidator();

    private final java.util.Set<Long> busy = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final SshCredentialCipher cipher;
    private final IdempotencyService idempotencyService;
    private final SshConnection sshConnection;
    private final AuditWriter auditWriter;
    private final LogPollingOrchestrator logPollingOrchestrator;
    private final StatusPollingOrchestrator statusPollingOrchestrator;
    private final java.util.List<com.bpl.orderapp.admin.notification.Notifier> notifiers;
    private final AccessGuard accessGuard;
    private final UserRepository userRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusStreakRepository streakRepository;
    private final ApplicationStatusTransitionRepository transitionRepository;
    private final ApplicationHealthConfigRepository healthConfigRepository;
    private final ApplicationLogLineRepository logLineRepository;

    public ApplicationController(
            SshCredentialCipher cipher,
            IdempotencyService idempotencyService,
            SshConnection sshConnection,
            AuditWriter auditWriter,
            LogPollingOrchestrator logPollingOrchestrator,
            StatusPollingOrchestrator statusPollingOrchestrator,
            java.util.List<com.bpl.orderapp.admin.notification.Notifier> notifiers,
            AccessGuard accessGuard,
            UserRepository userRepository,
            ApplicationRepository applicationRepository,
            ApplicationStatusStreakRepository streakRepository,
            ApplicationStatusTransitionRepository transitionRepository,
            ApplicationHealthConfigRepository healthConfigRepository,
            ApplicationLogLineRepository logLineRepository,
            AuditLogReader auditLogReader) {
        this.auditLogReader = auditLogReader;
        this.cipher = cipher;
        this.idempotencyService = idempotencyService;
        this.sshConnection = sshConnection;
        this.auditWriter = auditWriter;
        this.logPollingOrchestrator = logPollingOrchestrator;
        this.statusPollingOrchestrator = statusPollingOrchestrator;
        this.notifiers = notifiers;
        this.accessGuard = accessGuard;
        this.userRepository = userRepository;
        this.applicationRepository = applicationRepository;
        this.streakRepository = streakRepository;
        this.transitionRepository = transitionRepository;
        this.healthConfigRepository = healthConfigRepository;
        this.logLineRepository = logLineRepository;
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list() {
        org.springframework.security.core.Authentication auth =
                org.springframework.security.core.context.SecurityContextHolder.getContext()
                        .getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal())) {
            throw new com.bpl.orderapp.admin.common.InvalidCredentialsException();
        }
        String username = auth.getPrincipal().toString();
        com.bpl.orderapp.admin.user.User user = userRepository
                .findByUsername(username)
                .orElseThrow(com.bpl.orderapp.admin.common.InvalidCredentialsException::new);
        java.util.UUID userId = user.getId();
        String role = user.getRole();

        // A just-created application may not have a streak row yet (its first
        // status check hasn't landed); the repository returns null online for
        // it, which reads as offline here.
        List<ApplicationListRow> rows = ("SYS_ADMIN".equals(role) || "ADMIN".equals(role))
                ? applicationRepository.findAllWithStatus()
                : applicationRepository.findAssignedWithStatus(userId);

        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (ApplicationListRow row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.id());
            item.put("name", row.name());
            item.put("groupName", row.groupName());
            boolean online = Boolean.TRUE.equals(row.online());
            item.put("online", online);
            // Instant.toString() is ISO-8601 with a "Z", so the browser parses it
            // as UTC. Only meaningful while online (null while stopped).
            item.put(
                    "startedAt",
                    (online && row.streakStartedAt() != null)
                            ? row.streakStartedAt().toString()
                            : null);
            result.add(item);
        }
        return ResponseEntity.ok(result);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> getApplication(@PathVariable Long id) {
        accessGuard.require(Action.ACCESS_APPLICATION);
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", app.getId());
        body.put("name", app.getName());
        // getHostAddress(), not toString(): InetAddress.toString() adds a leading "/".
        body.put("serverIp", app.getServerIp().getHostAddress());
        body.put("sshUsername", app.getSshUsername());
        body.put("sshHostKeyFingerprint", app.getSshHostKeyFingerprint());
        body.put("startScript", app.getStartScript());
        body.put("emailStartMessage", app.getEmailStartMessage());
        body.put("emailStopMessage", app.getEmailStopMessage());
        body.put("emailExternalOnlineMessage", app.getEmailExternalOnlineMessage());
        body.put("emailExternalOfflineMessage", app.getEmailExternalOfflineMessage());
        body.put("smsStartMessage", app.getSmsStartMessage());
        body.put("smsStopMessage", app.getSmsStopMessage());
        body.put("smsExternalOnlineMessage", app.getSmsExternalOnlineMessage());
        body.put("smsExternalOfflineMessage", app.getSmsExternalOfflineMessage());
        body.put("stopScript", app.getStopScript());
        body.put("logScript", app.getLogScript());
        body.put("online", statusPollingOrchestrator.isOnline(id));
        return ResponseEntity.ok(body);
    }

    @GetMapping("/{id}/stats")
    public ResponseEntity<Map<String, Object>> getStats(@PathVariable Long id) {
        accessGuard.requireApplication(Action.LIST_APPLICATIONS, id);
        java.sql.Timestamp createdAt = java.sql.Timestamp.from(
                applicationRepository.findCreatedAtById(id).orElseThrow(NotFoundException::new));

        // Walk every recorded flip chronologically and sum the duration
        // spent in each state. A brand-new app with zero transitions yet
        // is assumed offline from creation (it starts stopped by design).
        List<ApplicationStatusTransition> transitions =
                transitionRepository.findByApplicationIdOrderByTransitionedAtAsc(id);

        long uptimeSeconds = 0;
        long downtimeSeconds = 0;
        Instant cursor = createdAt.toInstant();
        boolean state = false;
        for (ApplicationStatusTransition t : transitions) {
            Instant flipAt = t.getTransitionedAt();
            long delta = flipAt.getEpochSecond() - cursor.getEpochSecond();
            if (state) uptimeSeconds += delta;
            else downtimeSeconds += delta;
            cursor = flipAt;
            state = t.isOnline();
        }
        long tail = Instant.now().getEpochSecond() - cursor.getEpochSecond();
        if (state) uptimeSeconds += tail;
        else downtimeSeconds += tail;

        java.util.Optional<ApplicationStatusStreak> streak = streakRepository.findById(id);

        java.util.Optional<Instant> lastRan = auditLogReader.lastStartedAt(id);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("createdAt", createdAt.toInstant().toString());
        body.put("totalUptimeSeconds", uptimeSeconds);
        body.put("totalDowntimeSeconds", downtimeSeconds);
        body.put(
                "currentlyOnline", streak.map(ApplicationStatusStreak::isOnline).orElse(false));
        body.put(
                "currentStreakStartedAt",
                streak.map(s -> s.getStreakStartedAt().toString()).orElse(null));
        body.put("lastRanAt", lastRan.map(Instant::toString).orElse(null));
        body.put("lastWentOnlineAt", lastTransitionAt(id, true));
        body.put("lastWentOfflineAt", lastTransitionAt(id, false));
        body.put("recentTransitions", recentTransitions(id, 10));
        return ResponseEntity.ok(body);
    }

    @PostMapping("/test-connection")
    public ResponseEntity<Object> testConnection(@RequestBody Map<String, Object> req, HttpServletRequest httpRequest) {
        accessGuard.require(Action.UPDATE_APPLICATION);
        requireTextFields(req);
        String serverIp = (String) req.get("serverIp");
        String sshUsername = (String) req.get("sshUsername");
        String sshPassword = (String) req.get("sshPassword");
        String sshHostKeyFingerprint = (String) req.get("sshHostKeyFingerprint");
        if (serverIp == null || !serverIp.matches("^(\\d{1,3}\\.){3}\\d{1,3}$")) {
            throw invalid("serverIp must be a valid IPv4 address");
        }
        try {
            Map<String, Object> ok = new HashMap<>();
            if (sshHostKeyFingerprint == null || sshHostKeyFingerprint.isBlank()) {
                // First step: show the key. The password is only sent once it is confirmed.
                ok.put("status", "CONFIRM_HOST_KEY");
                ok.put("fingerprint", sshConnection.readHostKeyFingerprint(serverIp, sshUsername));
                return ResponseEntity.ok(ok);
            }
            sshConnection
                    .openUncached(serverIp, sshUsername, sshPassword, sshHostKeyFingerprint)
                    .disconnect();
            auditConnectionTest(serverIp, sshUsername, "SUCCESS", httpRequest);
            ok.put("status", "OK");
            ok.put("fingerprint", sshHostKeyFingerprint.trim());
            return ResponseEntity.ok(ok);
        } catch (Exception e) {
            log.error("SSH connection test failed for server={}", serverIp, e);
            auditConnectionTest(serverIp, sshUsername, "FAILURE", httpRequest);
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.BAD_GATEWAY,
                    e instanceof SecurityException
                            ? "SSH host key fingerprint mismatch"
                            : "Could not establish an SSH connection with the supplied details");
            problem.setType(URI.create("https://errors.bpl-orderapp.com/" + ErrorCode.SSH_CONNECTION_FAILED));
            problem.setTitle("Ssh Connection Failed");
            problem.setProperty("code", ErrorCode.SSH_CONNECTION_FAILED);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problem);
        }
    }

    private void auditConnectionTest(
            String serverIp, String sshUsername, String result, HttpServletRequest httpRequest) {
        try {
            var actor = currentActor();
            auditWriter.write(
                    "TEST_CONNECTION",
                    actor.get("username"),
                    actor.get("role"),
                    null,
                    null,
                    null,
                    Map.of("serverIp", serverIp, "sshUsername", String.valueOf(sshUsername)),
                    result,
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for TEST_CONNECTION", auditEx);
        }
    }

    @GetMapping("/{id}/logs")
    public ResponseEntity<List<Map<String, Object>>> getLogs(@PathVariable Long id) {
        accessGuard.requireApplication(Action.LIST_APPLICATIONS, id);
        requireExists(id);
        // Same JSON keys as before (line_number, content, captured_at); the
        // frontend's LogsBox reads them. captured_at is now an ISO-8601 instant.
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (ApplicationLogLine line : logLineRepository.findByApplicationIdOrderByLineNumberAsc(id)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("line_number", line.getLineNumber());
            row.put("content", line.getContent());
            row.put("captured_at", line.getCapturedAt().toString());
            rows.add(row);
        }
        return ResponseEntity.ok(rows);
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createApplication(
            @RequestBody Map<String, Object> req, HttpServletRequest httpRequest) {
        accessGuard.require(Action.CREATE_APPLICATION);
        requireTextFields(req);
        String name = requireName(req, "name", "Name");
        String serverIp = (String) req.get("serverIp");
        java.net.InetAddress serverAddress = IpAddresses.parseIpv4(serverIp);
        if (name != null && applicationRepository.existsByNameIgnoreCase(name)) {
            throw com.bpl.orderapp.admin.common.DuplicateNameException.application(name);
        }
        String sshUsername = requireSshUsername(req);
        String sshPassword = requireNonBlank(req, "sshPassword", "SSH password");
        String startScript = requireNonBlank(req, "startScript", "Start script");
        String stopScript = requireNonBlank(req, "stopScript", "Stop script");
        String logScript = requireNonBlank(req, "logScript", "Log script");
        String emailStartMessage = (String) req.get("emailStartMessage");
        String emailStopMessage = (String) req.get("emailStopMessage");
        String emailExternalOnlineMessage = (String) req.get("emailExternalOnlineMessage");
        String emailExternalOfflineMessage = (String) req.get("emailExternalOfflineMessage");
        String smsStartMessage = (String) req.get("smsStartMessage");
        String smsStopMessage = (String) req.get("smsStopMessage");
        String smsExternalOnlineMessage = (String) req.get("smsExternalOnlineMessage");
        String smsExternalOfflineMessage = (String) req.get("smsExternalOfflineMessage");
        rejectIfAnySmsTooLong(smsStartMessage, smsStopMessage, smsExternalOnlineMessage, smsExternalOfflineMessage);
        rejectIfAnyEmailTooLong(
                emailStartMessage, emailStopMessage, emailExternalOnlineMessage, emailExternalOfflineMessage);
        String fingerprint = (String) req.get("sshHostKeyFingerprint");
        requireFingerprintShape(fingerprint);
        if (fingerprint == null || fingerprint.isBlank()) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "SSH host key fingerprint is required: run Test Connection first");
        }
        String encPassword = cipher.encrypt(sshPassword);
        boolean validated = validateScripts(httpRequest, startScript, stopScript, logScript);

        Application newApp = new Application();
        newApp.setName(name);
        newApp.setServerIp(serverAddress);
        newApp.setSshUsername(sshUsername);
        newApp.setSshPasswordEnc(encPassword);
        newApp.setSshHostKeyFingerprint(fingerprint.trim());
        newApp.setStartScript(startScript);
        newApp.setStopScript(stopScript);
        newApp.setLogScript(logScript);
        newApp.setEmailStartMessage(emailStartMessage);
        newApp.setEmailStopMessage(emailStopMessage);
        newApp.setEmailExternalOnlineMessage(emailExternalOnlineMessage);
        newApp.setEmailExternalOfflineMessage(emailExternalOfflineMessage);
        newApp.setSmsStartMessage(smsStartMessage);
        newApp.setSmsStopMessage(smsStopMessage);
        newApp.setSmsExternalOnlineMessage(smsExternalOnlineMessage);
        newApp.setSmsExternalOfflineMessage(smsExternalOfflineMessage);
        Long newId = applicationRepository.save(newApp).getId();

        // Immediate first reading (STATUS-REDESIGN.md §4) rather than
        // sitting offline until the next scheduled tick.
        statusPollingOrchestrator.startPolling(newId);
        statusPollingOrchestrator.checkNow(newId);

        try {
            var actor = currentActor();
            auditWriter.write(
                    "CREATE_APPLICATION",
                    actor.get("username"),
                    actor.get("role"),
                    newId,
                    name,
                    null,
                    Map.of("serverIp", serverIp),
                    "SUCCESS",
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for CREATE_APPLICATION (id={})", newId, auditEx);
        }

        return saved(validated);
    }

    @PostMapping("/{id}/start")
    public ResponseEntity<Map<String, Object>> startApplication(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest) {
        accessGuard.requireApplication(Action.CONTROL_APPLICATION, id);
        return exclusively(id, () -> doStart(id, idempotencyKey, httpRequest));
    }

    private ResponseEntity<Map<String, Object>> doStart(
            Long id, String idempotencyKey, HttpServletRequest httpRequest) {
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        requireHealthMonitoring(id);
        idempotencyService.checkAndStore(
                idempotencyKey, accessGuard.currentCaller().userId(), id);

        // getHostAddress(), not toString(): toString() would give "/10.0.0.5" and SSH would fail.
        String host = app.getServerIp().getHostAddress();
        String user = app.getSshUsername();
        String encPass = app.getSshPasswordEnc();
        String fingerprint = app.getSshHostKeyFingerprint();
        String startScript = app.getStartScript();

        try {
            var startActor = currentActor();
            statusPollingOrchestrator.expectAction(id, startActor.get("username"), startActor.get("role"), true);
        } catch (Exception actorEx) {
            log.warn("Could not resolve actor for start of application id={}", id, actorEx);
        }

        statusPollingOrchestrator.pauseFor(id);
        boolean scriptSucceeded;
        try {
            String plainPass = cipher.decrypt(encPass);
            com.jcraft.jsch.Session session = sshConnection.connect(host, user, plainPass, fingerprint);
            SshConnection.SshResult result = sshConnection.runScriptWithTimeout(session, startScript, 120000);
            scriptSucceeded = result.exitCode == 0;
            if (!scriptSucceeded) {
                log.warn("Start script exited non-zero for application id={}", id);
            }
        } catch (Exception e) {
            log.error("Failed to run start script for application id={}", id, e);
            scriptSucceeded = false;
        } finally {
            statusPollingOrchestrator.resumeFor(id);
        }

        if (!scriptSucceeded) {
            statusPollingOrchestrator.clearExpectedAction(id);
            auditFailure("START_APPLICATION", id, "SSH_COMMAND_FAILED", httpRequest);
            Map<String, Object> body = new HashMap<>();
            body.put("code", "SSH_COMMAND_FAILED");
            return ResponseEntity.status(502).body(body);
        }

        boolean confirmed = waitForConfirmedStatus(id, true, START_CONFIRMATION_TIMEOUT_MS);
        if (!confirmed) {
            // The script ran, so the change may still arrive: keep remembering who asked for it.
            statusPollingOrchestrator.awaitLateResult(id);
            auditFailure("START_APPLICATION", id, "STATUS_CONFIRMATION_TIMEOUT", httpRequest);
            throw new StatusConfirmationTimeoutException(id, true);
        }
        statusPollingOrchestrator.clearExpectedAction(id);

        Map<String, Object> body = new HashMap<>();
        body.put("online", true);

        try {
            var actor = currentActor();
            auditWriter.write(
                    "START_APPLICATION",
                    actor.get("username"),
                    actor.get("role"),
                    id,
                    null,
                    null,
                    Map.of(),
                    "SUCCESS",
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for START_APPLICATION (id={})", id, auditEx);
        }
        notifyWebAppAction(id, com.bpl.orderapp.admin.notification.LifecycleEventType.STARTED_VIA_DASHBOARD);

        return ResponseEntity.ok(body);
    }

    @PostMapping("/{id}/stop")
    public ResponseEntity<Map<String, Object>> stopApplication(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest) {
        accessGuard.requireApplication(Action.CONTROL_APPLICATION, id);
        return exclusively(id, () -> doStop(id, idempotencyKey, httpRequest));
    }

    private ResponseEntity<Map<String, Object>> doStop(Long id, String idempotencyKey, HttpServletRequest httpRequest) {
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        requireHealthMonitoring(id);
        idempotencyService.checkAndStore(
                idempotencyKey, accessGuard.currentCaller().userId(), id);

        String host = app.getServerIp().getHostAddress();
        String user = app.getSshUsername();
        String encPass = app.getSshPasswordEnc();
        String fingerprint = app.getSshHostKeyFingerprint();
        String stopScript = app.getStopScript();

        try {
            var stopActor = currentActor();
            statusPollingOrchestrator.expectAction(id, stopActor.get("username"), stopActor.get("role"), false);
        } catch (Exception actorEx) {
            log.warn("Could not resolve actor for stop of application id={}", id, actorEx);
        }

        statusPollingOrchestrator.pauseFor(id);
        boolean scriptSucceeded;
        try {
            String plainPass = cipher.decrypt(encPass);
            com.jcraft.jsch.Session session = sshConnection.connect(host, user, plainPass, fingerprint);
            SshConnection.SshResult result = sshConnection.runScriptWithTimeout(session, stopScript, 120000);
            scriptSucceeded = result.exitCode == 0;
            if (!scriptSucceeded) {
                log.warn("Stop script exited non-zero for application id={}", id);
            }
        } catch (Exception e) {
            log.error("Failed to run stop script for application id={}", id, e);
            scriptSucceeded = false;
        } finally {
            statusPollingOrchestrator.resumeFor(id);
        }

        if (!scriptSucceeded) {
            statusPollingOrchestrator.clearExpectedAction(id);
            auditFailure("STOP_APPLICATION", id, "SSH_COMMAND_FAILED", httpRequest);
            Map<String, Object> body = new HashMap<>();
            body.put("code", "SSH_COMMAND_FAILED");
            return ResponseEntity.status(502).body(body);
        }

        boolean confirmed = waitForConfirmedStatus(id, false, STOP_CONFIRMATION_TIMEOUT_MS);
        if (!confirmed) {
            // The script ran, so the change may still arrive: keep remembering who asked for it.
            statusPollingOrchestrator.awaitLateResult(id);
            auditFailure("STOP_APPLICATION", id, "STATUS_CONFIRMATION_TIMEOUT", httpRequest);
            throw new StatusConfirmationTimeoutException(id, false);
        }
        statusPollingOrchestrator.clearExpectedAction(id);

        Map<String, Object> body = new HashMap<>();
        body.put("online", false);

        try {
            var actor = currentActor();
            auditWriter.write(
                    "STOP_APPLICATION",
                    actor.get("username"),
                    actor.get("role"),
                    id,
                    null,
                    null,
                    Map.of(),
                    "SUCCESS",
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for STOP_APPLICATION (id={})", id, auditEx);
        }
        notifyWebAppAction(id, com.bpl.orderapp.admin.notification.LifecycleEventType.STOPPED_VIA_DASHBOARD);

        return ResponseEntity.ok(body);
    }

    // Best-effort: notification failures must never affect the
    // start/stop flow above (audit write already happened, response
    // already prepared) — hence its own try/catch rather than
    // sharing the caller's, and called outside that caller's own
    // try/catch so a mail failure never gets logged as if it were an
    // audit-write failure.
    private void notifyWebAppAction(
            Long applicationId, com.bpl.orderapp.admin.notification.LifecycleEventType eventType) {
        if (notifiers.isEmpty()) {
            return;
        }
        try {
            var actor = currentActor();
            applicationRepository.findNameById(applicationId).ifPresent(appName -> {
                for (com.bpl.orderapp.admin.notification.Notifier notifier : notifiers) {
                    try {
                        notifier.notifyLifecycleEvent(
                                applicationId, appName, eventType, actor.get("username"), actor.get("role"), null);
                    } catch (Exception e) {
                        log.warn(
                                "Notification dispatch failed ({}) for application id={}",
                                notifier.getClass().getSimpleName(),
                                applicationId,
                                e);
                    }
                }
            });
        } catch (Exception e) {
            log.warn("Notification dispatch failed for application id={}", applicationId, e);
        }
    }

    // STATUS-REDESIGN.md §3 — poll on the dedicated status connection
    // until the expected state is confirmed, or the timeout elapses.
    private boolean waitForConfirmedStatus(Long id, boolean expectedOnline, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        boolean observed = statusPollingOrchestrator.checkNow(id);
        while (observed != expectedOnline && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(CONFIRMATION_POLL_INTERVAL_MS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
            observed = statusPollingOrchestrator.checkNow(id);
        }
        return observed == expectedOnline;
    }

    /**
     * ShellCheck gate (§12.3). Error-severity findings reject the save (400
     * SHELLCHECK_FAILED via ShellCheckFailedException). Fail-open ONLY when
     * ShellCheck itself is unavailable, and that case is audited.
     * Returns false then, so the caller can warn the person saving.
     */
    private boolean validateScripts(HttpServletRequest httpRequest, String... scripts) {
        try {
            for (String sc : scripts) shellCheck.validate(sc);
        } catch (ShellCheckValidator.ShellCheckUnavailableException e) {
            log.warn("ShellCheck unavailable; saving unvalidated scripts", e);
            try {
                var actor = currentActor();
                auditWriter.write(
                        "SHELLCHECK_UNAVAILABLE",
                        actor.get("username"),
                        actor.get("role"),
                        null,
                        null,
                        null,
                        Map.of("note", "scripts saved without validation"),
                        "SUCCESS",
                        httpRequest);
            } catch (Exception auditEx) {
                log.warn("Audit write failed for SHELLCHECK_UNAVAILABLE", auditEx);
            }
            return false;
        }
        return true;
    }

    private static ResponseEntity<Map<String, Object>> saved(boolean scriptsValidated) {
        return scriptsValidated
                ? ResponseEntity.ok().build()
                : ResponseEntity.ok(Map.of("warning", "Script validation unavailable: saved without checking."));
    }

    /** Start, stop, edit and delete of one application never overlap (single backend instance). */
    private <T> T exclusively(Long id, java.util.function.Supplier<T> action) {
        if (!busy.add(id)) {
            throw new ApplicationBusyException();
        }
        try {
            return action.get();
        } finally {
            busy.remove(id);
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> updateApplication(
            @PathVariable Long id, @RequestBody Map<String, Object> req, HttpServletRequest httpRequest) {
        accessGuard.require(Action.UPDATE_APPLICATION);
        return exclusively(id, () -> doUpdate(id, req, httpRequest));
    }

    private ResponseEntity<Map<String, Object>> doUpdate(
            Long id, Map<String, Object> req, HttpServletRequest httpRequest) {
        if (statusPollingOrchestrator.isOnline(id)) {
            return ResponseEntity.status(403).build();
        }

        requireTextFields(req);
        String name = requireName(req, "name", "Name");
        String serverIp = (String) req.get("serverIp");
        String sshUsername = requireSshUsername(req);
        String startScript = requireNonBlank(req, "startScript", "Start script");
        String stopScript = requireNonBlank(req, "stopScript", "Stop script");
        String logScript = requireNonBlank(req, "logScript", "Log script");
        String emailStartMessage = (String) req.get("emailStartMessage");
        String emailStopMessage = (String) req.get("emailStopMessage");
        String emailExternalOnlineMessage = (String) req.get("emailExternalOnlineMessage");
        String emailExternalOfflineMessage = (String) req.get("emailExternalOfflineMessage");
        String smsStartMessage = (String) req.get("smsStartMessage");
        String smsStopMessage = (String) req.get("smsStopMessage");
        String smsExternalOnlineMessage = (String) req.get("smsExternalOnlineMessage");
        String smsExternalOfflineMessage = (String) req.get("smsExternalOfflineMessage");
        rejectIfAnySmsTooLong(smsStartMessage, smsStopMessage, smsExternalOnlineMessage, smsExternalOfflineMessage);
        rejectIfAnyEmailTooLong(
                emailStartMessage, emailStopMessage, emailExternalOnlineMessage, emailExternalOfflineMessage);
        java.net.InetAddress serverAddress = IpAddresses.parseIpv4(serverIp);
        if (name != null && applicationRepository.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw com.bpl.orderapp.admin.common.DuplicateNameException.application(name);
        }
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);

        String sshPassword = (String) req.get("sshPassword");
        // Otherwise the stored password would be sent to a server it was never entered for.
        boolean newHost = !serverAddress.equals(app.getServerIp());
        if (newHost && (sshPassword == null || sshPassword.isBlank())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "The server address changed. Enter the SSH password again.");
        }
        boolean validated = validateScripts(httpRequest, startScript, stopScript, logScript);
        String oldHost = app.getServerIp() == null ? null : app.getServerIp().getHostAddress();
        String oldUser = app.getSshUsername();
        String oldFingerprint = app.getSshHostKeyFingerprint();
        app.setName(name);
        app.setServerIp(serverAddress);
        app.setSshUsername(sshUsername);
        String newFingerprint = (String) req.get("sshHostKeyFingerprint");
        requireFingerprintShape(newFingerprint);
        if (newFingerprint != null && !newFingerprint.isBlank()) {
            app.setSshHostKeyFingerprint(newFingerprint.trim());
        }
        // A blank password means "keep the stored one".
        if (sshPassword != null && !sshPassword.isBlank()) {
            app.setSshPasswordEnc(cipher.encrypt(sshPassword));
        }
        app.setStartScript(startScript);
        app.setStopScript(stopScript);
        app.setLogScript(logScript);
        app.setEmailStartMessage(emailStartMessage);
        app.setEmailStopMessage(emailStopMessage);
        app.setEmailExternalOnlineMessage(emailExternalOnlineMessage);
        app.setEmailExternalOfflineMessage(emailExternalOfflineMessage);
        app.setSmsStartMessage(smsStartMessage);
        app.setSmsStopMessage(smsStopMessage);
        app.setSmsExternalOnlineMessage(smsExternalOnlineMessage);
        app.setSmsExternalOfflineMessage(smsExternalOfflineMessage);
        applicationRepository.save(app);
        // The next connection then uses the saved details, not a session opened with the old ones.
        closeSshSessions(oldHost, oldUser, oldFingerprint);

        try {
            var actor = currentActor();
            auditWriter.write(
                    "UPDATE_APPLICATION",
                    actor.get("username"),
                    actor.get("role"),
                    id,
                    null,
                    null,
                    Map.of(),
                    "SUCCESS",
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for UPDATE_APPLICATION (id={})", id, auditEx);
        }

        return saved(validated);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteApplication(@PathVariable Long id, HttpServletRequest httpRequest) {
        accessGuard.require(Action.DELETE_APPLICATION);
        return exclusively(id, () -> doDelete(id, httpRequest));
    }

    private ResponseEntity<Void> doDelete(Long id, HttpServletRequest httpRequest) {
        if (statusPollingOrchestrator.isOnline(id)) {
            return ResponseEntity.status(409).build();
        }

        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        String host = app.getServerIp().getHostAddress();
        String user = app.getSshUsername();
        String fingerprint = app.getSshHostKeyFingerprint();

        statusPollingOrchestrator.stopPolling(id);
        logPollingOrchestrator.stopPolling(id);
        closeSshSessions(host, user, fingerprint);

        String deletedName = app.getName();
        applicationRepository.deleteById(id);

        try {
            var actor = currentActor();
            auditWriter.write(
                    "DELETE_APPLICATION",
                    actor.get("username"),
                    actor.get("role"),
                    id,
                    deletedName,
                    null,
                    Map.of(),
                    "SUCCESS",
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for DELETE_APPLICATION (id={})", id, auditEx);
        }

        return ResponseEntity.noContent().build();
    }

    private void closeSshSessions(String host, String user, String fingerprint) {
        sshConnection.closeConnection(host, user, fingerprint);
        sshConnection.closeConnection(host, user, fingerprint, SshConnection.LOG_PURPOSE);
    }

    private String lastTransitionAt(Long id, boolean online) {
        return transitionRepository
                .findFirstByApplicationIdAndOnlineOrderByTransitionedAtDesc(id, online)
                .map(t -> t.getTransitionedAt().toString())
                .orElse(null);
    }

    private List<Map<String, Object>> recentTransitions(Long id, int limit) {
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (ApplicationStatusTransition t : transitionRepository.findByApplicationIdOrderByTransitionedAtDesc(
                id, org.springframework.data.domain.PageRequest.of(0, limit))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("online", t.isOnline());
            row.put("at", t.getTransitionedAt().toString());
            out.add(row);
        }
        return out;
    }

    private void requireExists(Long id) {
        if (!applicationRepository.existsById(id)) {
            throw new NotFoundException();
        }
    }

    private void requireHealthMonitoring(Long id) {
        if (!healthConfigRepository.existsByApplicationIdAndEnabledTrue(id)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "Set up health monitoring for this application before starting or stopping it.");
        }
    }

    // The body is a plain map, so its types and required fields are checked here.
    private static void requireTextFields(Map<String, Object> req) {
        for (Map.Entry<String, Object> field : req.entrySet()) {
            if (field.getValue() != null && !(field.getValue() instanceof String)) {
                throw invalid(field.getKey() + " must be text");
            }
        }
    }

    private static String requireNonBlank(Map<String, Object> req, String key, String label) {
        String value = (String) req.get(key);
        if (value == null || value.isBlank()) {
            throw invalid(label + " is required");
        }
        return value;
    }

    private static String requireName(Map<String, Object> req, String key, String label) {
        // Trimmed, so "name" and "  name  " cannot both exist.
        String value = requireNonBlank(req, key, label).trim();
        if (value.length() > MAX_NAME_LENGTH || value.chars().anyMatch(Character::isISOControl)) {
            throw invalid(label + " must be at most " + MAX_NAME_LENGTH + " characters, on one line");
        }
        // Names are used in page addresses (/apps/<name>).
        if (value.equals(".") || value.equals("..") || value.chars().anyMatch(c -> "/\\?#%".indexOf(c) >= 0)) {
            throw invalid(label + " must not be . or .. or contain / \\ ? # %");
        }
        return value;
    }

    private static String requireSshUsername(Map<String, Object> req) {
        String value = requireName(req, "sshUsername", "SSH username");
        if (value.chars().anyMatch(Character::isWhitespace)) {
            throw invalid("SSH username must not contain spaces");
        }
        return value;
    }

    private static org.springframework.web.server.ResponseStatusException invalid(String reason) {
        return new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, reason);
    }

    private static final int MAX_EMAIL_TEMPLATE_LENGTH = 5_000;
    private static final int MAX_FINGERPRINT_LENGTH = 200;

    private static void rejectIfAnyEmailTooLong(String... messages) {
        for (String msg : messages) {
            if (msg != null && msg.length() > MAX_EMAIL_TEMPLATE_LENGTH) {
                throw invalid("Email message templates must be " + MAX_EMAIL_TEMPLATE_LENGTH + " characters or fewer");
            }
        }
    }

    private static void requireFingerprintShape(String fingerprint) {
        if (fingerprint != null
                && (fingerprint.length() > MAX_FINGERPRINT_LENGTH
                        || fingerprint.chars().anyMatch(Character::isISOControl))) {
            throw invalid("SSH host key fingerprint is not valid");
        }
    }

    private void rejectIfAnySmsTooLong(String... smsMessages) {
        for (String msg : smsMessages) {
            if (msg != null && msg.length() > 160) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST,
                        "SMS message templates must be 160 characters or fewer");
            }
        }
    }

    // A failed start or stop is still an attempt by a real person, so it is audited too.
    // Best-effort: an audit problem must not replace the error the caller gets.
    private void auditFailure(String action, Long id, String reason, HttpServletRequest httpRequest) {
        try {
            var actor = currentActor();
            auditWriter.write(
                    action,
                    actor.get("username"),
                    actor.get("role"),
                    id,
                    null,
                    null,
                    Map.of("reason", reason),
                    "FAILURE",
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for failed {} (id={})", action, id, auditEx);
        }
    }

    private Map<String, String> currentActor() {
        AccessGuard.Caller caller = accessGuard.currentCaller();
        return Map.of("username", caller.username(), "role", caller.role().name());
    }
}
