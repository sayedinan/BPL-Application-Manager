package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.watchtower.admin.audit.AuditLogReader;
import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.common.IdempotencyService;
import com.watchtower.admin.common.Role;
import com.watchtower.admin.common.SshCredentialCipher;
import com.watchtower.admin.health.ApplicationHealthConfigRepository;
import com.watchtower.admin.log.ApplicationLogLineRepository;
import com.watchtower.admin.log.LogPollingOrchestrator;
import com.watchtower.admin.security.AccessGuard;
import com.watchtower.admin.ssh.SshConnection;
import com.watchtower.admin.status.ApplicationStatusStreakRepository;
import com.watchtower.admin.status.ApplicationStatusTransitionRepository;
import com.watchtower.admin.status.StatusPollingOrchestrator;
import com.watchtower.admin.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ApplicationConflictAndWarningTest {

    private final SshConnection ssh = mock(SshConnection.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final AuditWriter auditWriter = mock(AuditWriter.class);
    private final SshCredentialCipher cipher = mock(SshCredentialCipher.class);
    private final PowerShellSyntaxCheck powershellCheck = mock(PowerShellSyntaxCheck.class);
    private ApplicationControllerFixture fixture;
    private ApplicationController controller;

    @BeforeEach
    void setUp() throws Exception {
        AccessGuard guard = mock(AccessGuard.class);
        when(guard.currentCaller()).thenReturn(new AccessGuard.Caller(UUID.randomUUID(), "alice", Role.SYS_ADMIN));
        ApplicationHealthConfigRepository health = mock(ApplicationHealthConfigRepository.class);
        when(health.existsByApplicationIdAndEnabledTrue(any())).thenReturn(true);
        Application app = new Application();
        app.setServerIp(InetAddress.getByName("192.0.2.1"));
        when(applications.findById(any())).thenReturn(Optional.of(app));
        Application saved = mock(Application.class);
        when(saved.getId()).thenReturn(1L);
        when(applications.save(any())).thenReturn(saved);
        fixture = new ApplicationControllerFixture(
                cipher,
                mock(IdempotencyService.class),
                ssh,
                auditWriter,
                mock(LogPollingOrchestrator.class),
                mock(StatusPollingOrchestrator.class),
                List.of(),
                guard,
                mock(UserRepository.class),
                applications,
                mock(ApplicationStatusStreakRepository.class),
                mock(ApplicationStatusTransitionRepository.class),
                health,
                mock(ApplicationLogLineRepository.class),
                mock(AuditLogReader.class));
        controller = fixture.controller(new ShellCheckValidator(), powershellCheck);
    }

    @Test
    void whileAStartIsRunningTheSameApplicationCannotBeStoppedEditedOrDeleted() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(ssh.connect(any(), anyInt(), any(), any(), any())).thenAnswer(i -> {
            running.countDown();
            release.await(10, TimeUnit.SECONDS);
            throw new IllegalStateException("unreachable");
        });
        CompletableFuture<?> first =
                CompletableFuture.supplyAsync(() -> controller.startApplication(1L, null, request));
        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            assertThatThrownBy(() -> controller.stopApplication(1L, null, request))
                    .isInstanceOf(ApplicationBusyException.class);
            assertThatThrownBy(() -> controller.startApplication(1L, null, request))
                    .isInstanceOf(ApplicationBusyException.class);
            assertThatThrownBy(() -> controller.updateApplication(1L, Map.of(), request))
                    .isInstanceOf(ApplicationBusyException.class);
            assertThatThrownBy(() -> controller.deleteApplication(1L, request))
                    .isInstanceOf(ApplicationBusyException.class);
        } finally {
            release.countDown();
        }
        first.get(5, TimeUnit.SECONDS);

        // The lock is released when the action ends, including a failed one.
        controller.deleteApplication(1L, request);
    }

    private Object create() {
        return create(null);
    }

    private Object create(String scriptType) {
        return create(scriptType, "true");
    }

    private Object create(String scriptType, String startScript) {
        return create(scriptType, startScript, "true");
    }

    private Object create(String scriptType, String startScript, String stopScript) {
        Map<String, Object> req = new java.util.HashMap<>(Map.of(
                "name",
                "a1",
                "serverIp",
                "192.0.2.1",
                "sshUsername",
                "u",
                "sshPassword",
                "p",
                "sshHostKeyFingerprint",
                "SHA256:x",
                "startScript",
                startScript,
                "stopScript",
                stopScript,
                "logScript",
                "true"));
        if (scriptType != null) {
            req.put("scriptType", scriptType);
        }
        return controller.createApplication(req, request);
    }

    private void shellCheck(boolean available) throws Exception {
        ShellCheckValidator validator = mock(ShellCheckValidator.class);
        if (!available) {
            when(validator.validate(any()))
                    .thenThrow(new ShellCheckValidator.ShellCheckUnavailableException("missing", null));
        }
        controller = fixture.controller(validator, powershellCheck);
    }

    @Test
    void savingWithoutScriptValidationSaysSo() throws Exception {
        shellCheck(false);

        assertThat(create().toString()).contains("Script validation unavailable");
    }

    private static final String PS_UNCHECKED =
            "PowerShell scripts could not be checked on the server: saved without checking.";
    private static final String CMD_WARNING = "cmd scripts get only basic checks: saved.";

    @Test
    void powershellScriptsSkipShellCheck() throws Exception {
        ShellCheckValidator validator = mock(ShellCheckValidator.class);
        controller = fixture.controller(validator, powershellCheck);
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(List.of(), false));
        String psScript = "$x = Get-Service; if ($x) { exit 1 }";

        for (String type : List.of("POWERSHELL", "CMD")) {
            org.springframework.http.ResponseEntity<?> response =
                    (org.springframework.http.ResponseEntity<?>) create(type, psScript);
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody())
                    .isEqualTo(new ApplicationResponses.Saved(type.equals("CMD") ? CMD_WARNING : PS_UNCHECKED));
        }

        verify(validator, never()).validate(any());
        verify(auditWriter, never())
                .write(eq("SHELLCHECK_UNAVAILABLE"), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void cmdScriptsGetBasicChecksOnly() throws Exception {
        ShellCheckValidator validator = mock(ShellCheckValidator.class);
        controller = fixture.controller(validator, powershellCheck);

        org.springframework.http.ResponseEntity<?> response =
                (org.springframework.http.ResponseEntity<?>) create("CMD", "if exist x (\n  echo a");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody())
                .isEqualTo(new ApplicationResponses.Saved(
                        CMD_WARNING + " Possible problems: start script line 1: \"(\" is never closed."));
        verify(validator, never()).validate(any());
        verify(powershellCheck, never()).check(any(), any(), any(), any());
    }

    @Test
    void updatingPowershellAndCmdApplicationsSkipsShellCheckWithoutScriptTypeInRequest() throws Exception {
        ShellCheckValidator validator = mock(ShellCheckValidator.class);
        controller = fixture.controller(validator, powershellCheck);
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(List.of(), false));

        for (ScriptType type : List.of(ScriptType.POWERSHELL, ScriptType.CMD)) {
            Application stored = new Application();
            stored.setServerIp(InetAddress.getByName("192.0.2.1"));
            stored.setScriptType(type);
            when(applications.findById(any())).thenReturn(Optional.of(stored));

            org.springframework.http.ResponseEntity<?> response =
                    controller.updateApplication(1L, updateRequest(), request);

            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody())
                    .isEqualTo(new ApplicationResponses.Saved(type == ScriptType.CMD ? CMD_WARNING : PS_UNCHECKED));
        }

        verify(validator, never()).validate(any());
        verify(auditWriter, never())
                .write(eq("SHELLCHECK_UNAVAILABLE"), any(), any(), any(), any(), any(), any(), any(), any());
    }

    private static Map<String, Object> updateRequest() {
        return Map.of(
                "name", "a1",
                "serverIp", "192.0.2.1",
                "sshUsername", "u",
                "startScript", "$x = Get-Service; if ($x) { exit 1 }",
                "stopScript", "true",
                "logScript", "true");
    }

    @Test
    void powershellSyntaxErrorsRefuseTheSave() {
        List<Map<String, String>> findings = List.of(
                Map.of("script", "stop", "line", "4", "message", "Missing closing '}'."),
                Map.of("script", "log", "line", "1", "message", "Unexpected token."));
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(findings, true));

        assertThatThrownBy(() -> create("POWERSHELL"))
                .isInstanceOf(PowerShellSyntaxCheck.SyntaxErrorException.class)
                .hasMessage("PowerShell syntax error in the stop script at line 4: Missing closing '}'. (and 1 more)");
        verify(applications, never()).save(any());
    }

    @Test
    void powershellCheckUnavailableSavesWithAWarning() {
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(List.of(), false));

        org.springframework.http.ResponseEntity<?> response =
                (org.springframework.http.ResponseEntity<?>) create("POWERSHELL");

        assertThat(response.getBody()).isEqualTo(new ApplicationResponses.Saved(PS_UNCHECKED));
        verify(applications).save(any());
    }

    @Test
    void powershellScriptsThatParseSaveWithoutAWarning() {
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(List.of(), true));

        org.springframework.http.ResponseEntity<?> response =
                (org.springframework.http.ResponseEntity<?>) create("POWERSHELL");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isNull();
    }

    @Test
    void theUpdateChecksWithTheStoredLogin() throws Exception {
        Application stored = new Application();
        stored.setServerIp(InetAddress.getByName("192.0.2.1"));
        stored.setScriptType(ScriptType.POWERSHELL);
        stored.setSshPasswordEnc("enc");
        stored.setSshHostKeyFingerprint("SHA256:stored");
        when(applications.findById(any())).thenReturn(Optional.of(stored));
        when(cipher.decrypt("enc")).thenReturn("stored-pw");
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(List.of(), true));

        controller.updateApplication(1L, updateRequest(), request);

        org.mockito.ArgumentCaptor<ServerLogin> captor = org.mockito.ArgumentCaptor.forClass(ServerLogin.class);
        verify(powershellCheck).check(captor.capture(), any(), any(), any());
        assertThat(captor.getValue()).isEqualTo(new ServerLogin("192.0.2.1", 22, "u", "stored-pw", "SHA256:stored"));
    }

    private ServerLogin updateLogin(Map<String, Object> extra, String enc) throws Exception {
        Application stored = new Application();
        stored.setServerIp(InetAddress.getByName("192.0.2.1"));
        stored.setScriptType(ScriptType.POWERSHELL);
        stored.setSshPasswordEnc(enc);
        stored.setSshHostKeyFingerprint("SHA256:stored");
        when(applications.findById(any())).thenReturn(Optional.of(stored));
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(List.of(), true));
        Map<String, Object> req = new java.util.HashMap<>(updateRequest());
        req.putAll(extra);

        controller.updateApplication(1L, req, request);

        org.mockito.ArgumentCaptor<ServerLogin> captor = org.mockito.ArgumentCaptor.forClass(ServerLogin.class);
        verify(powershellCheck).check(captor.capture(), any(), any(), any());
        return captor.getValue();
    }

    @Test
    void aPasswordInTheUpdateRequestWinsOverTheStoredOne() throws Exception {
        when(cipher.decrypt("enc")).thenReturn("stored-pw");
        assertThat(updateLogin(Map.of("sshPassword", "new-pw"), "enc").password())
                .isEqualTo("new-pw");
    }

    @Test
    void aFingerprintInTheUpdateRequestWinsOverTheStoredOne() throws Exception {
        // A new fingerprint needs the password again, so it comes with one.
        ServerLogin login = updateLogin(Map.of("sshHostKeyFingerprint", " SHA256:new ", "sshPassword", "pw"), "enc");
        assertThat(login.fingerprint()).isEqualTo("SHA256:new");
        assertThat(login.password()).isEqualTo("pw");
    }

    @Test
    void anUndecryptableStoredPasswordGivesTheCheckNoPassword() throws Exception {
        when(cipher.decrypt("enc")).thenThrow(new IllegalStateException("bad key"));
        assertThat(updateLogin(Map.of(), "enc").password()).isNull();
    }

    @Test
    void bashScriptsAreStillChecked() throws Exception {
        ShellCheckValidator validator = mock(ShellCheckValidator.class);
        when(validator.validate(any())).thenThrow(new ShellCheckValidator.ShellCheckFailedException(List.of()));
        controller = fixture.controller(validator, powershellCheck);

        assertThatThrownBy(() -> create("BASH")).isInstanceOf(ShellCheckValidator.ShellCheckFailedException.class);

        shellCheck(false);
        assertThat(create("BASH").toString()).contains("Script validation unavailable: saved without checking.");
        verify(auditWriter).write(eq("SHELLCHECK_UNAVAILABLE"), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void bashFindingsFromEveryScriptAreTaggedAndRefuseTheSave() throws Exception {
        ShellCheckValidator validator = mock(ShellCheckValidator.class);
        List<Map<String, String>> one = List.of(Map.of("line", "1", "message", "m"));
        when(validator.validate("bad1")).thenThrow(new ShellCheckValidator.ShellCheckFailedException(one));
        when(validator.validate("bad2")).thenThrow(new ShellCheckValidator.ShellCheckFailedException(one));
        controller = fixture.controller(validator, powershellCheck);

        assertThatThrownBy(() -> create("BASH", "bad1", "bad2"))
                .isInstanceOfSatisfying(
                        ShellCheckValidator.ShellCheckFailedException.class,
                        e -> assertThat(e.getFindings())
                                .containsExactly(
                                        Map.of("script", "start", "line", "1", "message", "m"),
                                        Map.of("script", "stop", "line", "1", "message", "m")));
        verify(applications, never()).save(any());
    }

    private Map<String, Object> checkRequest(String fingerprint) {
        Map<String, Object> req = new java.util.HashMap<>(Map.of(
                "serverIp", "192.0.2.1",
                "sshUsername", "u",
                "sshPassword", "p",
                "scriptType", "POWERSHELL",
                "startScript", "true",
                "stopScript", "true",
                "logScript", "true"));
        if (fingerprint != null) {
            req.put("sshHostKeyFingerprint", fingerprint);
        }
        return req;
    }

    private Application storedPowershellApp(String ip) throws Exception {
        Application stored = new Application();
        stored.setServerIp(InetAddress.getByName(ip));
        stored.setScriptType(ScriptType.POWERSHELL);
        stored.setSshPasswordEnc("enc");
        stored.setSshHostKeyFingerprint("SHA256:stored");
        when(applications.findById(any())).thenReturn(Optional.of(stored));
        return stored;
    }

    @Test
    void checkReturnsPowershellFindingsWithoutSaving() {
        List<Map<String, String>> findings = List.of(Map.of("script", "start", "line", "1", "message", "bad"));
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(findings, true));

        org.springframework.http.ResponseEntity<?> response =
                controller.checkScripts(checkRequest("SHA256:x"), request);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(new ApplicationResponses.ScriptCheck(findings, null));
        verify(applications, never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(auditWriter);
    }

    @Test
    void checkReturnsTheUncheckedWarning() {
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(List.of(), false));

        org.springframework.http.ResponseEntity<?> response =
                controller.checkScripts(checkRequest("SHA256:x"), request);

        assertThat(response.getBody())
                .isEqualTo(new ApplicationResponses.ScriptCheck(
                        List.of(), "PowerShell scripts could not be checked on the server: not checked."));
    }

    @Test
    void checkOfCmdScriptsDoesNotSayTheyWereSaved() {
        Map<String, Object> req = checkRequest(null);
        req.put("scriptType", "CMD");
        req.put("startScript", "if exist x (\n  echo a");

        org.springframework.http.ResponseEntity<?> response = controller.checkScripts(req, request);

        assertThat(response.getBody())
                .isEqualTo(new ApplicationResponses.ScriptCheck(
                        List.of(),
                        "cmd scripts get only basic checks."
                                + " Possible problems: start script line 1: \"(\" is never closed."));
        verify(applications, never()).save(any());
    }

    @Test
    void checkOfANewPowershellAppNeedsAFingerprint() {
        assertThatThrownBy(() -> controller.checkScripts(checkRequest(null), request))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(400);
                    assertThat(e.getReason())
                            .isEqualTo("SSH host key fingerprint is required: run Test Connection first");
                });
        verify(powershellCheck, never()).check(any(), any(), any(), any());
    }

    @Test
    void checkOfAnExistingAppUsesTheStoredPassword() throws Exception {
        storedPowershellApp("192.0.2.1");
        when(cipher.decrypt("enc")).thenReturn("stored-pw");
        when(powershellCheck.check(any(), any(), any(), any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(List.of(), true));
        Map<String, Object> req = checkRequest(null);
        req.remove("sshPassword");

        controller.checkScripts(1L, req, request);

        org.mockito.ArgumentCaptor<ServerLogin> captor = org.mockito.ArgumentCaptor.forClass(ServerLogin.class);
        verify(powershellCheck).check(captor.capture(), any(), any(), any());
        assertThat(captor.getValue().password()).isEqualTo("stored-pw");
    }

    @Test
    void checkOfAnExistingAppWithANewAddressNeedsThePassword() throws Exception {
        storedPowershellApp("192.0.2.1");
        Map<String, Object> req = checkRequest(null);
        req.remove("sshPassword");
        req.put("serverIp", "192.0.2.9");

        assertThatThrownBy(() -> controller.checkScripts(1L, req, request))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(400);
                    assertThat(e.getReason())
                            .isEqualTo("The server address or port changed. Enter the SSH password again.");
                });
        verify(powershellCheck, never()).check(any(), any(), any(), any());
    }

    @Test
    void savingWithScriptValidationHasNoWarning() throws Exception {
        shellCheck(true);

        assertThat(create().toString()).doesNotContain("validation unavailable");
    }
}
