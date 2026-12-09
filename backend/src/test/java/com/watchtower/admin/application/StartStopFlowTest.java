package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.watchtower.admin.audit.AuditLogReader;
import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.common.IdempotencyConflictException;
import com.watchtower.admin.common.IdempotencyService;
import com.watchtower.admin.common.Role;
import com.watchtower.admin.common.SshCredentialCipher;
import com.watchtower.admin.health.ApplicationHealthConfigRepository;
import com.watchtower.admin.log.ApplicationLogLineRepository;
import com.watchtower.admin.log.LogPollingOrchestrator;
import com.watchtower.admin.notification.LifecycleEventType;
import com.watchtower.admin.notification.Notifier;
import com.watchtower.admin.security.AccessGuard;
import com.watchtower.admin.ssh.SshConnection;
import com.watchtower.admin.status.ApplicationStatusStreakRepository;
import com.watchtower.admin.status.ApplicationStatusTransitionRepository;
import com.watchtower.admin.status.StatusConfirmationTimeoutException;
import com.watchtower.admin.status.StatusPollingOrchestrator;
import com.watchtower.admin.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.ResponseEntity;

/** The order of everything a start or stop does. Nothing is really connected to. */
class StartStopFlowTest {

    private static final long APP_ID = 7L;

    private final SshConnection ssh = mock(SshConnection.class);
    private final SshCredentialCipher cipher = mock(SshCredentialCipher.class);
    private final IdempotencyService idempotency = mock(IdempotencyService.class);
    private final AuditWriter audit = mock(AuditWriter.class);
    private final StatusPollingOrchestrator status = mock(StatusPollingOrchestrator.class);
    private final Notifier notifier = mock(Notifier.class);
    private final AccessGuard guard = mock(AccessGuard.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final UUID userId = UUID.randomUUID();
    private final com.jcraft.jsch.Session session = mock(com.jcraft.jsch.Session.class);
    private final Application app = new Application();

    private ApplicationController controller;

    @BeforeEach
    void setUp() throws Exception {
        when(cipher.decrypt("encrypted")).thenReturn("plain");
        when(guard.currentCaller()).thenReturn(new AccessGuard.Caller(userId, "alice", Role.ADMIN));
        when(ssh.connect("192.0.2.10", 22, "deploy", "plain", "fingerprint")).thenReturn(session);
        scriptExitsWith(0);
        ApplicationHealthConfigRepository health = mock(ApplicationHealthConfigRepository.class);
        when(health.existsByApplicationIdAndEnabledTrue(APP_ID)).thenReturn(true);
        ApplicationRepository applications = mock(ApplicationRepository.class);
        app.setServerIp(InetAddress.getByName("192.0.2.10"));
        app.setSshUsername("deploy");
        app.setSshPasswordEnc("encrypted");
        app.setSshHostKeyFingerprint("fingerprint");
        app.setStartScript("start it");
        app.setStopScript("stop it");
        when(applications.findById(APP_ID)).thenReturn(Optional.of(app));
        when(applications.findNameById(APP_ID)).thenReturn(Optional.of("Orders"));
        controller = new ApplicationControllerFixture(
                        cipher,
                        idempotency,
                        ssh,
                        audit,
                        mock(LogPollingOrchestrator.class),
                        status,
                        List.of(notifier),
                        guard,
                        mock(UserRepository.class),
                        applications,
                        mock(ApplicationStatusStreakRepository.class),
                        mock(ApplicationStatusTransitionRepository.class),
                        health,
                        mock(ApplicationLogLineRepository.class),
                        mock(AuditLogReader.class))
                .controller();
    }

    private void scriptExitsWith(int exitCode) throws Exception {
        when(ssh.runScriptWithTimeout(eq(session), anyString(), eq(120000)))
                .thenReturn(new SshConnection.SshResult("", exitCode));
    }

    @Test
    void aPowerShellAppSendsTheWrappedScript() throws Exception {
        app.setScriptType(ScriptType.POWERSHELL);
        ScriptCommand.Run run = ScriptCommand.build(ScriptType.POWERSHELL, "start it");
        when(ssh.runScriptWithTimeout(eq(session), eq(ScriptCommand.WINDOWS_COMMAND), anyString(), eq(120000)))
                .thenReturn(new SshConnection.SshResult("", 0));

        when(status.checkNow(APP_ID)).thenReturn(true);

        controller.startApplication(APP_ID, "key-1", request);

        verify(ssh).runScriptWithTimeout(session, ScriptCommand.WINDOWS_COMMAND, run.stdin(), 120000);
        verify(ssh, never()).runScriptWithTimeout(any(), anyString(), org.mockito.ArgumentMatchers.anyInt());
    }

    private void verifySuccess(String action, boolean online, String script, LifecycleEventType event)
            throws Exception {
        InOrder order = inOrder(idempotency, status, ssh, audit, notifier);
        order.verify(idempotency).checkAndStore("key-1", userId, APP_ID);
        order.verify(status).expectAction(APP_ID, "alice", "ADMIN", online);
        order.verify(status).pauseFor(APP_ID);
        order.verify(ssh).connect("192.0.2.10", 22, "deploy", "plain", "fingerprint");
        order.verify(ssh).runScriptWithTimeout(session, script, 120000);
        order.verify(status).resumeFor(APP_ID);
        order.verify(status).checkNow(APP_ID);
        order.verify(status).clearExpectedAction(APP_ID);
        order.verify(audit)
                .write(
                        eq(action),
                        eq("alice"),
                        eq("ADMIN"),
                        eq(APP_ID),
                        isNull(),
                        isNull(),
                        eq(Map.of()),
                        eq("SUCCESS"),
                        eq(request));
        order.verify(notifier).notifyLifecycleEvent(APP_ID, "Orders", event, "alice", "ADMIN", null);
        verify(status, never()).awaitLateResult(APP_ID);
    }

    @Test
    void aConfirmedStartDoesEverythingInOrder() throws Exception {
        when(status.checkNow(APP_ID)).thenReturn(true);

        ResponseEntity<Map<String, Object>> response = controller.startApplication(APP_ID, "key-1", request);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(Map.of("online", true));
        verifySuccess("START_APPLICATION", true, "start it", LifecycleEventType.STARTED_VIA_DASHBOARD);
    }

    @Test
    void theApplicationsOwnPortIsUsed() throws Exception {
        app.setSshPort(2222);
        when(ssh.connect("192.0.2.10", 2222, "deploy", "plain", "fingerprint")).thenReturn(session);
        when(status.checkNow(APP_ID)).thenReturn(true);

        ResponseEntity<Map<String, Object>> response = controller.startApplication(APP_ID, "key-1", request);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        verify(ssh).connect("192.0.2.10", 2222, "deploy", "plain", "fingerprint");
        verify(ssh, never()).connect(eq("192.0.2.10"), eq(22), anyString(), anyString(), anyString());
    }

    @Test
    void aConfirmedStopDoesEverythingInOrder() throws Exception {
        when(status.checkNow(APP_ID)).thenReturn(false);

        ResponseEntity<Map<String, Object>> response = controller.stopApplication(APP_ID, "key-1", request);

        assertThat(response.getBody()).isEqualTo(Map.of("online", false));
        verifySuccess("STOP_APPLICATION", false, "stop it", LifecycleEventType.STOPPED_VIA_DASHBOARD);
    }

    @Test
    void confirmationIsAskedAgainUntilItArrives() {
        when(status.checkNow(APP_ID)).thenReturn(false, true);

        assertThat(controller
                        .startApplication(APP_ID, null, request)
                        .getStatusCode()
                        .value())
                .isEqualTo(200);

        verify(status, org.mockito.Mockito.times(2)).checkNow(APP_ID);
    }

    @Test
    void aFailedScriptStopsThereAndForgetsTheExpectedChange() throws Exception {
        scriptExitsWith(3);

        ResponseEntity<Map<String, Object>> response = controller.startApplication(APP_ID, null, request);

        assertThat(response.getStatusCode().value()).isEqualTo(502);
        assertThat(response.getBody()).isEqualTo(Map.of("code", "SSH_COMMAND_FAILED"));
        InOrder order = inOrder(status);
        order.verify(status).resumeFor(APP_ID);
        order.verify(status).clearExpectedAction(APP_ID);
        verify(status, never()).checkNow(APP_ID);
        org.mockito.Mockito.verifyNoInteractions(notifier);
    }

    /** Takes the 15 seconds that a stop waits for confirmation. */
    @Test
    void anUnconfirmedStopKeepsWaitingForALateResult() throws Exception {
        when(status.checkNow(APP_ID)).thenReturn(true);

        assertThatThrownBy(() -> controller.stopApplication(APP_ID, null, request))
                .isInstanceOf(StatusConfirmationTimeoutException.class);

        verify(status).awaitLateResult(APP_ID);
        verify(status, never()).clearExpectedAction(APP_ID);
        verify(audit)
                .write(
                        eq("STOP_APPLICATION"),
                        eq("alice"),
                        eq("ADMIN"),
                        eq(APP_ID),
                        isNull(),
                        isNull(),
                        eq(Map.of("reason", "STATUS_CONFIRMATION_TIMEOUT")),
                        eq("FAILURE"),
                        eq(request));
        org.mockito.Mockito.verifyNoInteractions(notifier);
    }

    @Test
    void aRepeatedRequestKeyRunsNothing() throws Exception {
        doThrow(new IdempotencyConflictException()).when(idempotency).checkAndStore("key-1", userId, APP_ID);

        assertThatThrownBy(() -> controller.startApplication(APP_ID, "key-1", request))
                .isInstanceOf(IdempotencyConflictException.class);

        org.mockito.Mockito.verifyNoInteractions(ssh, status, audit, notifier);
    }

    @Test
    void aFailingAlertDoesNotFailTheStart() {
        when(status.checkNow(APP_ID)).thenReturn(true);
        doThrow(new IllegalStateException("mail down"))
                .when(notifier)
                .notifyLifecycleEvent(any(), any(), any(), any(), any(), any());

        assertThat(controller
                        .startApplication(APP_ID, null, request)
                        .getStatusCode()
                        .value())
                .isEqualTo(200);
    }
}
