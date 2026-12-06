package com.watchtower.admin.application;

import com.watchtower.admin.audit.AuditLogReader;
import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.common.DuplicateNameException;
import com.watchtower.admin.common.ErrorCode;
import com.watchtower.admin.common.IdempotencyService;
import com.watchtower.admin.common.InvalidCredentialsException;
import com.watchtower.admin.common.NotFoundException;
import com.watchtower.admin.common.SshCredentialCipher;
import com.watchtower.admin.health.ApplicationHealthConfigRepository;
import com.watchtower.admin.log.ApplicationLogLine;
import com.watchtower.admin.log.ApplicationLogLineRepository;
import com.watchtower.admin.log.LogPollingOrchestrator;
import com.watchtower.admin.notification.Notifier;
import com.watchtower.admin.security.AccessGuard;
import com.watchtower.admin.security.Action;
import com.watchtower.admin.ssh.SshConnection;
import com.watchtower.admin.status.ApplicationStatusStreakRepository;
import com.watchtower.admin.status.ApplicationStatusTransitionRepository;
import com.watchtower.admin.status.StatusPollingOrchestrator;
import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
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

    // Tests replace it.
    private PowerShellSyntaxCheck powershellCheck;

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
        this.powershellCheck = new PowerShellSyntaxCheck(sshConnection);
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
        body.put("sshPort", app.getSshPort());
        body.put("scriptType", app.getScriptType().name());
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
        int sshPort = ApplicationInput.optionalSshPort(req);
        try {
            Map<String, Object> ok = new HashMap<>();
            if (sshHostKeyFingerprint == null || sshHostKeyFingerprint.isBlank()) {
                // First step: show the key. The password is only sent once it is confirmed.
                ok.put("status", "CONFIRM_HOST_KEY");
                ok.put("fingerprint", sshConnection.readHostKeyFingerprint(serverIp, sshPort, sshUsername));
                return ResponseEntity.ok(ok);
            }
            ServerOs os;
            com.jcraft.jsch.Session session =
                    sshConnection.openUncached(serverIp, sshPort, sshUsername, sshPassword, sshHostKeyFingerprint);
            try {
                os = ServerOsProbe.detect(sshConnection, session);
            } finally {
                session.disconnect();
            }
            auditConnectionTest(serverIp, sshPort, sshUsername, "SUCCESS", httpRequest);
            ok.put("status", "OK");
            ok.put("serverOs", os.name());
            ok.put("fingerprint", sshHostKeyFingerprint.trim());
            return ResponseEntity.ok(ok);
        } catch (Exception e) {
            log.error("SSH connection test failed for server={} port={}", serverIp, sshPort, e);
            auditConnectionTest(serverIp, sshPort, sshUsername, "FAILURE", httpRequest);
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.BAD_GATEWAY,
                    e instanceof SecurityException
                            ? "SSH host key fingerprint mismatch"
                            : "Could not establish an SSH connection with the supplied details");
            problem.setType(URI.create("https://errors.watchtower.app/" + ErrorCode.SSH_CONNECTION_FAILED));
            problem.setTitle("Ssh Connection Failed");
            problem.setProperty("code", ErrorCode.SSH_CONNECTION_FAILED);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problem);
        }
    }

    private void auditConnectionTest(
            String serverIp, int sshPort, String sshUsername, String result, HttpServletRequest httpRequest) {
        try {
            var actor = currentActor();
            auditWriter.write(
                    "TEST_CONNECTION",
                    actor.get("username"),
                    actor.get("role"),
                    null,
                    null,
                    null,
                    Map.of("serverIp", serverIp, "sshPort", sshPort, "sshUsername", String.valueOf(sshUsername)),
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
        int sshPort = ApplicationInput.optionalSshPort(req);
        ScriptType scriptType = ApplicationInput.optionalScriptType(req, ScriptType.BASH);
        String encPassword = cipher.encrypt(sshPassword);
        ServerLogin login = scriptType == ScriptType.POWERSHELL
                ? new ServerLogin(serverAddress.getHostAddress(), sshPort, sshUsername, sshPassword, fingerprint.trim())
                : null;
        String warning = validateScripts(scriptType, login, httpRequest, startScript, stopScript, logScript);

        Application newApp = new Application();
        newApp.setName(name);
        newApp.setServerIp(serverAddress);
        newApp.setSshPort(sshPort);
        newApp.setScriptType(scriptType);
        newApp.setSshUsername(sshUsername);
        newApp.setSshPasswordEnc(encPassword);
        newApp.setSshHostKeyFingerprint(fingerprint.trim());
        newApp.setStartScript(startScript);
        newApp.setStopScript(stopScript);
        newApp.setLogScript(logScript);
        messages.applyTo(newApp);
        Long newId = applicationRepository.save(newApp).getId();

        // Immediate first reading (docs/ARCHITECTURE.md) rather than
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
                    Map.of("serverIp", serverIp, "sshPort", sshPort, "scriptType", scriptType.name()),
                    "SUCCESS",
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for CREATE_APPLICATION (id={})", newId, auditEx);
        }

        return saved(warning);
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
     * Returns the warning to show the person saving, or null when the scripts
     * were checked. PowerShell scripts are parsed on the server (a parse error refuses the save);
     * cmd scripts are never refused.
     */
    private String validateScripts(
            ScriptType scriptType,
            ServerLogin login,
            HttpServletRequest httpRequest,
            String startScript,
            String stopScript,
            String logScript) {
        if (scriptType == ScriptType.POWERSHELL) {
            PowerShellSyntaxCheck.Result result = powershellCheck.check(login, startScript, stopScript, logScript);
            if (!result.findings().isEmpty()) {
                throw new PowerShellSyntaxCheck.SyntaxErrorException(result.findings());
            }
            return result.allChecked()
                    ? null
                    : "PowerShell scripts could not be checked on the server: saved without checking.";
        }
        if (scriptType == ScriptType.CMD) {
            return CmdScriptCheck.warning(startScript, stopScript, logScript);
        }
        try {
            for (String sc : new String[] {startScript, stopScript, logScript}) shellCheck.validate(sc);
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
            return "Script validation unavailable: saved without checking.";
        }
        return null;
    }

    /** The stored password, or null when there is none or it cannot be decrypted. */
    private String storedPassword(Application app) {
        try {
            String enc = app.getSshPasswordEnc();
            return enc == null ? null : cipher.decrypt(enc);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static ResponseEntity<Map<String, Object>> saved(String warning) {
        return warning == null ? ResponseEntity.ok().build() : ResponseEntity.ok(Map.of("warning", warning));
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
        int sshPort = ApplicationInput.optionalSshPort(req);
        if (name != null && applicationRepository.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw DuplicateNameException.application(name);
        }
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        ScriptType scriptType = ApplicationInput.optionalScriptType(req, app.getScriptType());

        String sshPassword = (String) req.get("sshPassword");
        // Otherwise the stored password would be sent to a server it was never entered for.
        boolean newHost = !serverAddress.equals(app.getServerIp()) || sshPort != app.getSshPort();
        if (newHost && (sshPassword == null || sshPassword.isBlank())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The server address or port changed. Enter the SSH password again.");
        }
        String newFingerprint = (String) req.get("sshHostKeyFingerprint");
        ApplicationInput.requireFingerprintShape(newFingerprint);
        // The stored fingerprint belongs to the old server; keeping it would leave a key that never matches.
        if (newHost && (newFingerprint == null || newFingerprint.isBlank())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The server address or port changed. Run Test Connection to confirm the server's host key.");
        }
        // Same reason: the stored password must not go to a server with a different host key.
        boolean newKey = newFingerprint != null
                && !newFingerprint.isBlank()
                && !newFingerprint.trim().equals(app.getSshHostKeyFingerprint());
        if (newKey && (sshPassword == null || sshPassword.isBlank())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The server's host key changed. Enter the SSH password again.");
        }
        ServerLogin login = null;
        if (scriptType == ScriptType.POWERSHELL) {
            boolean hasNewFingerprint = newFingerprint != null && !newFingerprint.isBlank();
            login = new ServerLogin(
                    serverAddress.getHostAddress(),
                    sshPort,
                    sshUsername,
                    sshPassword != null && !sshPassword.isBlank() ? sshPassword : storedPassword(app),
                    hasNewFingerprint ? newFingerprint.trim() : app.getSshHostKeyFingerprint());
        }
        String warning = validateScripts(scriptType, login, httpRequest, startScript, stopScript, logScript);
        String oldHost = app.getServerIp() == null ? null : app.getServerIp().getHostAddress();
        int oldPort = app.getSshPort();
        String oldUser = app.getSshUsername();
        String oldFingerprint = app.getSshHostKeyFingerprint();
        app.setName(name);
        app.setServerIp(serverAddress);
        app.setSshPort(sshPort);
        app.setScriptType(scriptType);
        app.setSshUsername(sshUsername);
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
        closeSshSessions(oldHost, oldPort, oldUser, oldFingerprint);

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

        return saved(warning);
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
        int port = app.getSshPort();
        String user = app.getSshUsername();
        String fingerprint = app.getSshHostKeyFingerprint();

        statusPollingOrchestrator.stopPolling(id);
        logPollingOrchestrator.stopPolling(id);
        closeSshSessions(host, port, user, fingerprint);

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

    private void closeSshSessions(String host, int port, String user, String fingerprint) {
        sshConnection.closeConnection(host, port, user, fingerprint);
        sshConnection.closeConnection(host, port, user, fingerprint, SshConnection.LOG_PURPOSE);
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
