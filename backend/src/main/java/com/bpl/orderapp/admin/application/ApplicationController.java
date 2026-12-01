package com.bpl.orderapp.admin.application;

import com.bpl.orderapp.admin.audit.AuditLogReader;
import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.common.DuplicateNameException;
import com.bpl.orderapp.admin.common.ErrorCode;
import com.bpl.orderapp.admin.common.IdempotencyService;
import com.bpl.orderapp.admin.common.InvalidCredentialsException;
import com.bpl.orderapp.admin.common.NotFoundException;
import com.bpl.orderapp.admin.common.SshCredentialCipher;
import com.bpl.orderapp.admin.health.ApplicationHealthConfigRepository;
import com.bpl.orderapp.admin.log.ApplicationLogLine;
import com.bpl.orderapp.admin.log.ApplicationLogLineRepository;
import com.bpl.orderapp.admin.log.LogPollingOrchestrator;
import com.bpl.orderapp.admin.notification.Notifier;
import com.bpl.orderapp.admin.security.AccessGuard;
import com.bpl.orderapp.admin.security.Action;
import com.bpl.orderapp.admin.ssh.SshConnection;
import com.bpl.orderapp.admin.status.ApplicationStatusStreakRepository;
import com.bpl.orderapp.admin.status.ApplicationStatusTransitionRepository;
import com.bpl.orderapp.admin.status.StatusPollingOrchestrator;
import com.bpl.orderapp.admin.user.User;
import com.bpl.orderapp.admin.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * The application endpoints: list, details, statistics, log lines, create, edit, delete, start, stop and
 * the connection test. Start and stop are in {@link StartStopFlow}.
 *
 * <p>This class never sets whether an application is online. Only the health check does, through
 * {@link StatusPollingOrchestrator}.
 */
@RestController
@RequestMapping("/api/v1/applications")
public class ApplicationController {

    private static final Logger log = LoggerFactory.getLogger(ApplicationController.class);

    private final StartStopFlow startStop;
    private final ApplicationStatistics statistics;
    // Injected by Spring; the default only serves a controller built by hand.
    @Autowired
    private ShellCheckValidator shellCheck = new ShellCheckValidator();

    private final Set<Long> busy = ConcurrentHashMap.newKeySet();
    private final SshCredentialCipher cipher;
    private final SshConnection sshConnection;
    private final AuditWriter auditWriter;
    private final LogPollingOrchestrator logPollingOrchestrator;
    private final StatusPollingOrchestrator statusPollingOrchestrator;
    private final AccessGuard accessGuard;
    private final UserRepository userRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationHealthConfigRepository healthConfigRepository;
    private final ApplicationLogLineRepository logLineRepository;

    public ApplicationController(
            SshCredentialCipher cipher,
            IdempotencyService idempotencyService,
            SshConnection sshConnection,
            AuditWriter auditWriter,
            LogPollingOrchestrator logPollingOrchestrator,
            StatusPollingOrchestrator statusPollingOrchestrator,
            List<Notifier> notifiers,
            AccessGuard accessGuard,
            UserRepository userRepository,
            ApplicationRepository applicationRepository,
            ApplicationStatusStreakRepository streakRepository,
            ApplicationStatusTransitionRepository transitionRepository,
            ApplicationHealthConfigRepository healthConfigRepository,
            ApplicationLogLineRepository logLineRepository,
            AuditLogReader auditLogReader) {
        this.cipher = cipher;
        this.sshConnection = sshConnection;
        this.auditWriter = auditWriter;
        this.logPollingOrchestrator = logPollingOrchestrator;
        this.statusPollingOrchestrator = statusPollingOrchestrator;
        this.accessGuard = accessGuard;
        this.userRepository = userRepository;
        this.applicationRepository = applicationRepository;
        this.healthConfigRepository = healthConfigRepository;
        this.logLineRepository = logLineRepository;
        this.startStop = new StartStopFlow(
                cipher,
                idempotencyService,
                sshConnection,
                auditWriter,
                statusPollingOrchestrator,
                notifiers,
                accessGuard,
                applicationRepository,
                healthConfigRepository);
        this.statistics = new ApplicationStatistics(
                applicationRepository, streakRepository, transitionRepository, auditLogReader);
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal())) {
            throw new InvalidCredentialsException();
        }
        String username = auth.getPrincipal().toString();
        User user = userRepository.findByUsername(username).orElseThrow(InvalidCredentialsException::new);
        UUID userId = user.getId();
        String role = user.getRole();

        // A just-created application may not have a streak row yet (its first
        // status check hasn't landed); the repository returns null online for
        // it, which reads as offline here.
        List<ApplicationListRow> rows = ("SYS_ADMIN".equals(role) || "ADMIN".equals(role))
                ? applicationRepository.findAllWithStatus()
                : applicationRepository.findAssignedWithStatus(userId);

        List<Map<String, Object>> result = new ArrayList<>();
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
        return ResponseEntity.ok(statistics.of(id));
    }

    @PostMapping("/test-connection")
    public ResponseEntity<Object> testConnection(@RequestBody Map<String, Object> req, HttpServletRequest httpRequest) {
        accessGuard.require(Action.UPDATE_APPLICATION);
        ApplicationInput.requireTextFields(req);
        String serverIp = (String) req.get("serverIp");
        String sshUsername = (String) req.get("sshUsername");
        String sshPassword = (String) req.get("sshPassword");
        String sshHostKeyFingerprint = (String) req.get("sshHostKeyFingerprint");
        if (serverIp == null || !serverIp.matches("^(\\d{1,3}\\.){3}\\d{1,3}$")) {
            throw ApplicationInput.invalid("serverIp must be a valid IPv4 address");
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
        List<Map<String, Object>> rows = new ArrayList<>();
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
        ApplicationInput.requireTextFields(req);
        String name = ApplicationInput.requireName(req, "name", "Name");
        String serverIp = (String) req.get("serverIp");
        InetAddress serverAddress = IpAddresses.parseIpv4(serverIp);
        if (name != null && applicationRepository.existsByNameIgnoreCase(name)) {
            throw DuplicateNameException.application(name);
        }
        String sshUsername = ApplicationInput.requireSshUsername(req);
        String sshPassword = ApplicationInput.requireNonBlank(req, "sshPassword", "SSH password");
        String startScript = ApplicationInput.requireNonBlank(req, "startScript", "Start script");
        String stopScript = ApplicationInput.requireNonBlank(req, "stopScript", "Stop script");
        String logScript = ApplicationInput.requireNonBlank(req, "logScript", "Log script");
        CustomMessages messages = CustomMessages.from(req);
        messages.requireShortEnough();
        String fingerprint = (String) req.get("sshHostKeyFingerprint");
        ApplicationInput.requireFingerprintShape(fingerprint);
        if (fingerprint == null || fingerprint.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "SSH host key fingerprint is required: run Test Connection first");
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
        messages.applyTo(newApp);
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
        return exclusively(id, () -> startStop.run(StartStopAction.START, id, idempotencyKey, httpRequest));
    }

    @PostMapping("/{id}/stop")
    public ResponseEntity<Map<String, Object>> stopApplication(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest) {
        accessGuard.requireApplication(Action.CONTROL_APPLICATION, id);
        return exclusively(id, () -> startStop.run(StartStopAction.STOP, id, idempotencyKey, httpRequest));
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
    private <T> T exclusively(Long id, Supplier<T> action) {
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

        ApplicationInput.requireTextFields(req);
        String name = ApplicationInput.requireName(req, "name", "Name");
        String serverIp = (String) req.get("serverIp");
        String sshUsername = ApplicationInput.requireSshUsername(req);
        String startScript = ApplicationInput.requireNonBlank(req, "startScript", "Start script");
        String stopScript = ApplicationInput.requireNonBlank(req, "stopScript", "Stop script");
        String logScript = ApplicationInput.requireNonBlank(req, "logScript", "Log script");
        CustomMessages messages = CustomMessages.from(req);
        messages.requireShortEnough();
        InetAddress serverAddress = IpAddresses.parseIpv4(serverIp);
        if (name != null && applicationRepository.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw DuplicateNameException.application(name);
        }
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);

        String sshPassword = (String) req.get("sshPassword");
        // Otherwise the stored password would be sent to a server it was never entered for.
        boolean newHost = !serverAddress.equals(app.getServerIp());
        if (newHost && (sshPassword == null || sshPassword.isBlank())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The server address changed. Enter the SSH password again.");
        }
        boolean validated = validateScripts(httpRequest, startScript, stopScript, logScript);
        String oldHost = app.getServerIp() == null ? null : app.getServerIp().getHostAddress();
        String oldUser = app.getSshUsername();
        String oldFingerprint = app.getSshHostKeyFingerprint();
        app.setName(name);
        app.setServerIp(serverAddress);
        app.setSshUsername(sshUsername);
        String newFingerprint = (String) req.get("sshHostKeyFingerprint");
        ApplicationInput.requireFingerprintShape(newFingerprint);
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
        messages.applyTo(app);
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

    private void requireExists(Long id) {
        if (!applicationRepository.existsById(id)) {
            throw new NotFoundException();
        }
    }

    private Map<String, String> currentActor() {
        AccessGuard.Caller caller = accessGuard.currentCaller();
        return Map.of("username", caller.username(), "role", caller.role().name());
    }
}
