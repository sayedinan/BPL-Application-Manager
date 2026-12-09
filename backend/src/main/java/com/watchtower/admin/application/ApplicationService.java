package com.watchtower.admin.application;

import static com.watchtower.admin.application.ApplicationInput.isPresent;

import com.jcraft.jsch.Session;
import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.common.DuplicateNameException;
import com.watchtower.admin.common.NotFoundException;
import com.watchtower.admin.common.SshCredentialCipher;
import com.watchtower.admin.log.LogPollingOrchestrator;
import com.watchtower.admin.security.AccessGuard;
import com.watchtower.admin.ssh.SshConnection;
import com.watchtower.admin.status.StatusPollingOrchestrator;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Creating, editing and deleting applications, and the connection test. Every input check throws a 400
 * whose text the browser shows; the order of the checks decides which mistake is reported first, and
 * ApplicationEndpointsTest pins that order.
 *
 * <p>Callers make sure the application is not online and not busy (see ApplicationController).
 */
@Service
class ApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ApplicationService.class);

    private final SshCredentialCipher cipher;
    private final SshConnection sshConnection;
    private final AuditWriter auditWriter;
    private final AccessGuard accessGuard;
    private final ApplicationRepository applicationRepository;
    private final StatusPollingOrchestrator statusPolling;
    private final LogPollingOrchestrator logPolling;
    private final ShellCheckValidator shellCheck;

    // Not final: ApplicationEndpointsTest swaps in a stub, because a real check against the
    // documentation-only test address waits for the connect timeout.
    private PowerShellSyntaxCheck powershellCheck;

    ApplicationService(
            SshCredentialCipher cipher,
            SshConnection sshConnection,
            AuditWriter auditWriter,
            AccessGuard accessGuard,
            ApplicationRepository applicationRepository,
            StatusPollingOrchestrator statusPolling,
            LogPollingOrchestrator logPolling,
            ShellCheckValidator shellCheck,
            PowerShellSyntaxCheck powershellCheck) {
        this.cipher = cipher;
        this.sshConnection = sshConnection;
        this.auditWriter = auditWriter;
        this.accessGuard = accessGuard;
        this.applicationRepository = applicationRepository;
        this.statusPolling = statusPolling;
        this.logPolling = logPolling;
        this.shellCheck = shellCheck;
        this.powershellCheck = powershellCheck;
    }

    /** The connection could not be made; the message is safe to show. */
    static final class ConnectionTestFailedException extends RuntimeException {
        ConnectionTestFailedException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Without a fingerprint, reads the server's host key for the person to confirm; the password is only
     * sent once it is confirmed. With one, logs in and detects the server OS.
     */
    ApplicationResponses.ConnectionTest testConnection(ApplicationRequest req, HttpServletRequest httpRequest) {
        String serverIp = req.serverIp();
        IpAddresses.parseIpv4(serverIp);
        int sshPort = ApplicationInput.optionalSshPort(req.sshPort());
        String fingerprint = req.sshHostKeyFingerprint();
        try {
            if (!isPresent(fingerprint)) {
                return ApplicationResponses.ConnectionTest.confirmHostKey(
                        sshConnection.readHostKeyFingerprint(serverIp, sshPort, req.sshUsername()));
            }
            ServerOs os;
            Session session =
                    sshConnection.openUncached(serverIp, sshPort, req.sshUsername(), req.sshPassword(), fingerprint);
            try {
                os = ServerOsProbe.detect(sshConnection, session);
            } finally {
                session.disconnect();
            }
            auditConnectionTest(req, sshPort, "SUCCESS", httpRequest);
            return ApplicationResponses.ConnectionTest.ok(os, fingerprint.trim());
        } catch (Exception e) {
            log.error("SSH connection test failed for server={} port={}", serverIp, sshPort, e);
            auditConnectionTest(req, sshPort, "FAILURE", httpRequest);
            throw new ConnectionTestFailedException(
                    e instanceof SecurityException
                            ? "SSH host key fingerprint mismatch"
                            : "Could not establish an SSH connection with the supplied details",
                    e);
        }
    }

    private void auditConnectionTest(ApplicationRequest req, int sshPort, String result, HttpServletRequest r) {
        audit(
                "TEST_CONNECTION",
                null,
                null,
                Map.of(
                        "serverIp",
                        req.serverIp(),
                        "sshPort",
                        sshPort,
                        "sshUsername",
                        String.valueOf(req.sshUsername())),
                result,
                r);
    }

    /** Checks the scripts of a not-yet-saved application. Saves and audits nothing. */
    ApplicationResponses.ScriptCheck checkScripts(ApplicationRequest req) {
        InetAddress serverAddress = IpAddresses.parseIpv4(req.serverIp());
        String sshUsername = ApplicationInput.requireSshUsername(req.sshUsername());
        Scripts scripts = Scripts.require(req);
        String fingerprint = req.sshHostKeyFingerprint();
        ApplicationInput.requireFingerprintShape(fingerprint);
        int sshPort = ApplicationInput.optionalSshPort(req.sshPort());
        ScriptType scriptType = ApplicationInput.optionalScriptType(req.scriptType(), ScriptType.BASH);
        ServerLogin login = null;
        if (scriptType == ScriptType.POWERSHELL) {
            String sshPassword = ApplicationInput.requireNonBlank(req.sshPassword(), "SSH password");
            if (!isPresent(fingerprint)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "SSH host key fingerprint is required: run Test Connection first");
            }
            login = new ServerLogin(
                    serverAddress.getHostAddress(), sshPort, sshUsername, sshPassword, fingerprint.trim());
        }
        ScriptCheckRun run = runChecks(scriptType, login, scripts);
        return new ApplicationResponses.ScriptCheck(run.findings(), run.warning());
    }

    /** Checks the scripts of an existing application as {@link #update} would, without saving anything. */
    ApplicationResponses.ScriptCheck checkScripts(Long id, ApplicationRequest req) {
        String sshUsername = ApplicationInput.requireSshUsername(req.sshUsername());
        Scripts scripts = Scripts.require(req);
        InetAddress serverAddress = IpAddresses.parseIpv4(req.serverIp());
        int sshPort = ApplicationInput.optionalSshPort(req.sshPort());
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        ScriptType scriptType = ApplicationInput.optionalScriptType(req.scriptType(), app.getScriptType());
        String newPassword = req.sshPassword();
        String newFingerprint = req.sshHostKeyFingerprint();
        requireCredentialsForChangedServer(app, serverAddress, sshPort, newPassword, newFingerprint);

        ServerLogin login = null;
        if (scriptType == ScriptType.POWERSHELL) {
            String fingerprint = isPresent(newFingerprint) ? newFingerprint.trim() : app.getSshHostKeyFingerprint();
            login = new ServerLogin(
                    serverAddress.getHostAddress(),
                    sshPort,
                    sshUsername,
                    isPresent(newPassword) ? newPassword : storedPassword(app),
                    fingerprint);
        }
        ScriptCheckRun run = runChecks(scriptType, login, scripts);
        return new ApplicationResponses.ScriptCheck(run.findings(), run.warning());
    }

    /** Returns the warning to show the person saving, or null. */
    String create(ApplicationRequest req, HttpServletRequest httpRequest) {
        String name = ApplicationInput.requireName(req.name(), "Name");
        InetAddress serverAddress = IpAddresses.parseIpv4(req.serverIp());
        if (applicationRepository.existsByNameIgnoreCase(name)) {
            throw DuplicateNameException.application(name);
        }
        String sshUsername = ApplicationInput.requireSshUsername(req.sshUsername());
        String sshPassword = ApplicationInput.requireNonBlank(req.sshPassword(), "SSH password");
        Scripts scripts = Scripts.require(req);
        req.messages().requireShortEnough();
        String fingerprint = req.sshHostKeyFingerprint();
        ApplicationInput.requireFingerprintShape(fingerprint);
        if (!isPresent(fingerprint)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "SSH host key fingerprint is required: run Test Connection first");
        }
        int sshPort = ApplicationInput.optionalSshPort(req.sshPort());
        ScriptType scriptType = ApplicationInput.optionalScriptType(req.scriptType(), ScriptType.BASH);
        String encPassword = cipher.encrypt(sshPassword);
        ServerLogin login = scriptType == ScriptType.POWERSHELL
                ? new ServerLogin(serverAddress.getHostAddress(), sshPort, sshUsername, sshPassword, fingerprint.trim())
                : null;
        String warning = validateScripts(scriptType, login, scripts, httpRequest);

        Application app = new Application();
        app.setName(name);
        app.setServerIp(serverAddress);
        app.setSshPort(sshPort);
        app.setScriptType(scriptType);
        app.setSshUsername(sshUsername);
        app.setSshPasswordEnc(encPassword);
        app.setSshHostKeyFingerprint(fingerprint.trim());
        scripts.applyTo(app);
        req.messages().applyTo(app);
        Long newId = applicationRepository.save(app).getId();

        // Immediate first reading (docs/ARCHITECTURE.md) rather than
        // sitting offline until the next scheduled tick.
        statusPolling.startPolling(newId);
        statusPolling.checkNow(newId);

        audit(
                "CREATE_APPLICATION",
                newId,
                name,
                Map.of("serverIp", req.serverIp(), "sshPort", sshPort, "scriptType", scriptType.name()),
                "SUCCESS",
                httpRequest);
        return warning;
    }

    /** Returns the warning to show the person saving, or null. A blank password or fingerprint keeps the stored one. */
    String update(Long id, ApplicationRequest req, HttpServletRequest httpRequest) {
        String name = ApplicationInput.requireName(req.name(), "Name");
        String sshUsername = ApplicationInput.requireSshUsername(req.sshUsername());
        Scripts scripts = Scripts.require(req);
        req.messages().requireShortEnough();
        InetAddress serverAddress = IpAddresses.parseIpv4(req.serverIp());
        int sshPort = ApplicationInput.optionalSshPort(req.sshPort());
        if (applicationRepository.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw DuplicateNameException.application(name);
        }
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        ScriptType scriptType = ApplicationInput.optionalScriptType(req.scriptType(), app.getScriptType());
        String newPassword = req.sshPassword();
        String newFingerprint = req.sshHostKeyFingerprint();
        requireCredentialsForChangedServer(app, serverAddress, sshPort, newPassword, newFingerprint);

        String fingerprint = isPresent(newFingerprint) ? newFingerprint.trim() : app.getSshHostKeyFingerprint();
        ServerLogin login = scriptType == ScriptType.POWERSHELL
                ? new ServerLogin(
                        serverAddress.getHostAddress(),
                        sshPort,
                        sshUsername,
                        isPresent(newPassword) ? newPassword : storedPassword(app),
                        fingerprint)
                : null;
        String warning = validateScripts(scriptType, login, scripts, httpRequest);

        String oldHost = app.getServerIp() == null ? null : app.getServerIp().getHostAddress();
        int oldPort = app.getSshPort();
        String oldUser = app.getSshUsername();
        String oldFingerprint = app.getSshHostKeyFingerprint();
        app.setName(name);
        app.setServerIp(serverAddress);
        app.setSshPort(sshPort);
        app.setScriptType(scriptType);
        app.setSshUsername(sshUsername);
        app.setSshHostKeyFingerprint(fingerprint);
        if (isPresent(newPassword)) {
            app.setSshPasswordEnc(cipher.encrypt(newPassword));
        }
        scripts.applyTo(app);
        req.messages().applyTo(app);
        applicationRepository.save(app);
        // The next connection then uses the saved details, not a session opened with the old ones.
        closeSshSessions(oldHost, oldPort, oldUser, oldFingerprint);

        audit("UPDATE_APPLICATION", id, null, Map.of(), "SUCCESS", httpRequest);
        return warning;
    }

    /**
     * The stored password and host key belong to the server they were entered for. When the address, port
     * or host key changes, the person must enter the password again, so the stored one is never sent to
     * a different server; and a new address or port needs a newly confirmed host key, since the stored
     * one would never match.
     */
    private static void requireCredentialsForChangedServer(
            Application app, InetAddress address, int port, String newPassword, String newFingerprint) {
        boolean newHost = !address.equals(app.getServerIp()) || port != app.getSshPort();
        if (newHost && !isPresent(newPassword)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The server address or port changed. Enter the SSH password again.");
        }
        ApplicationInput.requireFingerprintShape(newFingerprint);
        if (newHost && !isPresent(newFingerprint)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The server address or port changed. Run Test Connection to confirm the server's host key.");
        }
        boolean newKey = isPresent(newFingerprint) && !newFingerprint.trim().equals(app.getSshHostKeyFingerprint());
        if (newKey && !isPresent(newPassword)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The server's host key changed. Enter the SSH password again.");
        }
    }

    void delete(Long id, HttpServletRequest httpRequest) {
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        statusPolling.stopPolling(id);
        logPolling.stopPolling(id);
        closeSshSessions(
                app.getServerIp().getHostAddress(),
                app.getSshPort(),
                app.getSshUsername(),
                app.getSshHostKeyFingerprint());
        applicationRepository.deleteById(id);
        audit("DELETE_APPLICATION", id, app.getName(), Map.of(), "SUCCESS", httpRequest);
    }

    /** The three scripts every application needs, checked in this order. */
    private record Scripts(String start, String stop, String log) {

        static Scripts require(ApplicationRequest req) {
            return new Scripts(
                    ApplicationInput.requireNonBlank(req.startScript(), "Start script"),
                    ApplicationInput.requireNonBlank(req.stopScript(), "Stop script"),
                    ApplicationInput.requireNonBlank(req.logScript(), "Log script"));
        }

        void applyTo(Application app) {
            app.setStartScript(start);
            app.setStopScript(stop);
            app.setLogScript(log);
        }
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
            ScriptType scriptType, ServerLogin login, Scripts scripts, HttpServletRequest httpRequest) {
        ScriptCheckRun run = runChecks(scriptType, login, scripts);
        if (scriptType == ScriptType.POWERSHELL && !run.findings().isEmpty()) {
            throw new PowerShellSyntaxCheck.SyntaxErrorException(run.findings());
        }
        if (run.shellCheckFailed()) {
            throw new ShellCheckValidator.ShellCheckFailedException(run.findings());
        }
        if (run.shellCheckUnavailable()) {
            log.warn("ShellCheck unavailable; saving unvalidated scripts");
            audit(
                    "SHELLCHECK_UNAVAILABLE",
                    null,
                    null,
                    Map.of("note", "scripts saved without validation"),
                    "SUCCESS",
                    httpRequest);
        }
        if (run.warning() == null) {
            return null;
        }
        if (scriptType == ScriptType.CMD) {
            return CmdScriptCheck.forSave(run.warning());
        }
        return run.warning().replace("not checked.", "saved without checking.");
    }

    /**
     * Result of checking the scripts without saving. {@code warning} uses the check wording
     * ("not checked."); shellCheckFailed is true when any bash script had findings.
     */
    private record ScriptCheckRun(
            List<Map<String, String>> findings,
            String warning,
            boolean shellCheckUnavailable,
            boolean shellCheckFailed) {}

    /** Runs the checks for the script type. Never throws for findings and never audits. */
    private ScriptCheckRun runChecks(ScriptType scriptType, ServerLogin login, Scripts scripts) {
        if (scriptType == ScriptType.POWERSHELL) {
            PowerShellSyntaxCheck.Result result =
                    powershellCheck.check(login, scripts.start(), scripts.stop(), scripts.log());
            return new ScriptCheckRun(
                    result.findings(),
                    result.allChecked() ? null : "PowerShell scripts could not be checked on the server: not checked.",
                    false,
                    false);
        }
        if (scriptType == ScriptType.CMD) {
            String warning = CmdScriptCheck.warning(scripts.start(), scripts.stop(), scripts.log());
            return new ScriptCheckRun(List.of(), warning, false, false);
        }
        List<Map<String, String>> findings = new java.util.ArrayList<>();
        boolean failed = false;
        String[] names = {"start", "stop", "log"};
        String[] bodies = {scripts.start(), scripts.stop(), scripts.log()};
        for (int i = 0; i < bodies.length; i++) {
            try {
                shellCheck.validate(bodies[i]);
            } catch (ShellCheckValidator.ShellCheckFailedException e) {
                failed = true;
                for (Map<String, String> finding : e.getFindings()) {
                    Map<String, String> tagged = new java.util.LinkedHashMap<>();
                    tagged.put("script", names[i]);
                    tagged.putAll(finding);
                    findings.add(tagged);
                }
            } catch (ShellCheckValidator.ShellCheckUnavailableException e) {
                return new ScriptCheckRun(List.of(), "Script validation unavailable: not checked.", true, false);
            }
        }
        return new ScriptCheckRun(findings, null, false, failed);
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

    private void closeSshSessions(String host, int port, String user, String fingerprint) {
        sshConnection.closeConnection(host, port, user, fingerprint);
        sshConnection.closeConnection(host, port, user, fingerprint, SshConnection.LOG_PURPOSE);
    }

    private void audit(
            String action,
            Long appId,
            String appName,
            Map<String, Object> detail,
            String result,
            HttpServletRequest httpRequest) {
        AuditWriter.bestEffort(action + (appId == null ? "" : " (id=" + appId + ")"), () -> {
            AccessGuard.Caller caller = accessGuard.currentCaller();
            auditWriter.write(
                    action, caller.username(), caller.role().name(), appId, appName, null, detail, result, httpRequest);
        });
    }
}
