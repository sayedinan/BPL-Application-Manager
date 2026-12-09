package com.watchtower.admin.log;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.watchtower.admin.application.Application;
import com.watchtower.admin.application.ApplicationRepository;
import com.watchtower.admin.application.ScriptCommand;
import com.watchtower.admin.application.ScriptType;
import com.watchtower.admin.common.SshCredentialCipher;
import com.watchtower.admin.ssh.SshConnection;
import com.watchtower.admin.status.ApplicationStatusStreakRepository;
import com.watchtower.admin.websocket.WebSocketBroadcast;
import com.watchtower.admin.websocket.WebSocketSubscriptionRepository;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** What ends up in the stored log when polls repeat, fail and recover. */
class LogPollingTest {

    private final List<ApplicationLogLine> stored = new ArrayList<>();
    private final SshConnection ssh = mock(SshConnection.class);
    private final ApplicationLogLineRepository lines = mock(ApplicationLogLineRepository.class);
    private final WebSocketBroadcast broadcast = mock(WebSocketBroadcast.class);
    private final ApplicationRepository apps = mock(ApplicationRepository.class);
    private final WebSocketSubscriptionRepository viewers = mock(WebSocketSubscriptionRepository.class);
    private LogPollingOrchestrator poller;

    @BeforeEach
    void setUp() throws Exception {
        when(lines.save(any())).thenAnswer(i -> {
            stored.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(lines.findByApplicationIdOrderByLineNumberAsc(1L)).thenAnswer(i -> List.copyOf(stored));
        when(lines.findFirstByApplicationIdOrderByLineNumberDesc(1L))
                .thenAnswer(i -> stored.isEmpty() ? Optional.empty() : Optional.of(stored.get(stored.size() - 1)));
        Application app = new Application();
        app.setServerIp(InetAddress.getByName("192.0.2.1"));
        when(apps.findById(1L)).thenReturn(Optional.of(app));
        when(viewers.countByTopicKey("1")).thenReturn(1L);
        SshCredentialCipher cipher = mock(SshCredentialCipher.class);
        poller = new LogPollingOrchestrator(
                cipher,
                ssh,
                apps,
                mock(ApplicationStatusStreakRepository.class),
                new LogLineStore(lines, broadcast),
                viewers);
    }

    @AfterEach
    void shutDown() {
        poller.shutdownScheduler();
    }

    private void poll(String output) throws Exception {
        org.mockito.Mockito.doReturn(new SshConnection.SshResult(output, 0))
                .when(ssh)
                .runScriptWithTimeout(any(), any(), anyInt());
        ReflectionTestUtils.invokeMethod(poller, "pollOnce", 1L);
    }

    private void failingPoll(String reason) throws Exception {
        org.mockito.Mockito.doThrow(new RuntimeException(reason))
                .when(ssh)
                .runScriptWithTimeout(any(), any(), anyInt());
        ReflectionTestUtils.invokeMethod(poller, "pollOnce", 1L);
    }

    private List<String> contents() {
        return stored.stream().map(ApplicationLogLine::getContent).toList();
    }

    @Test
    void recoveringFromAFailureDoesNotRepeatOldLines() throws Exception {
        poll("a\nb\n");
        failingPoll("timeout");
        poll("a\nb\nc\n");

        assertThat(contents()).containsExactly("a", "b", "[ERROR] Log poll failed: timeout", "c");
    }

    @Test
    void theSameFailureRepeatingIsRecordedOnceUntilSomethingChanges() throws Exception {
        poll("a\n");
        for (int i = 0; i < 20; i++) failingPoll("timeout");
        failingPoll("refused");
        poll("a\nb\n");
        failingPoll("refused");

        assertThat(contents())
                .containsExactly(
                        "a",
                        "[ERROR] Log poll failed: timeout",
                        "[ERROR] Log poll failed: refused",
                        "b",
                        "[ERROR] Log poll failed: refused");
    }

    @Test
    void aNewLineThatRepeatsTheLastOneDoesNotHideTheLinesBeforeIt() throws Exception {
        poll("start\nheartbeat\n");
        poll("start\nheartbeat\nwork done\nheartbeat\n");

        assertThat(contents()).containsExactly("start", "heartbeat", "work done", "heartbeat");
    }

    @Test
    void linesAreNumberedFromOneAndEachIsSentToViewers() throws Exception {
        poll("a\nb\n");
        poll("a\nb\nc\n");

        assertThat(stored).extracting(ApplicationLogLine::getLineNumber).containsExactly(1L, 2L, 3L);
        org.mockito.InOrder sent = org.mockito.Mockito.inOrder(broadcast);
        for (ApplicationLogLine line : stored) {
            sent.verify(broadcast)
                    .broadcast(
                            1L,
                            line.getContent(),
                            line.getLineNumber(),
                            line.getCapturedAt().toString());
        }
        sent.verifyNoMoreInteractions();
    }

    @Test
    void onlyTheNewestFiveHundredLinesAreKept() throws Exception {
        stored.add(new ApplicationLogLine(1L, 700L, "old", java.time.Instant.now()));

        poll("old\nnew\n");

        org.mockito.Mockito.verify(lines).deleteUpToLine(1L, 201L);
    }

    @Test
    void aRunThatTimesOutKeepsWholeLinesAndIsNotAFailure() throws Exception {
        org.mockito.Mockito.doReturn(new SshConnection.SshResult("a\nb\nhalf", -1))
                .when(ssh)
                .runScriptWithTimeout(any(), any(), anyInt());

        ReflectionTestUtils.invokeMethod(poller, "pollOnce", 1L);

        assertThat(contents()).containsExactly("a", "b");
    }

    @Test
    void aTimeoutWithoutAWholeLineAndABadExitCodeAreReported() throws Exception {
        org.mockito.Mockito.doReturn(new SshConnection.SshResult("half", -1), new SshConnection.SshResult("x\n", 2))
                .when(ssh)
                .runScriptWithTimeout(any(), any(), anyInt());

        ReflectionTestUtils.invokeMethod(poller, "pollOnce", 1L);
        ReflectionTestUtils.invokeMethod(poller, "pollOnce", 1L);

        assertThat(contents())
                .containsExactly(
                        "[ERROR] Log poll failed: the log script did not finish in time",
                        "x",
                        "[ERROR] Log poll failed: the log script exited with code 2");
    }

    @Test
    void aPowerShellLogScriptIsWrappedAndCleaned() throws Exception {
        Application app = apps.findById(1L).orElseThrow();
        app.setScriptType(ScriptType.POWERSHELL);
        app.setLogScript("Get-Content app.log");
        ScriptCommand.Run run = ScriptCommand.build(ScriptType.POWERSHELL, "Get-Content app.log");
        org.mockito.Mockito.doReturn(new SshConnection.SshResult("\uFEFFone\r\ntwo\r\n", 0))
                .when(ssh)
                .runScriptWithTimeout(any(), eq(run.command()), eq(run.stdin()), anyInt());

        ReflectionTestUtils.invokeMethod(poller, "pollOnce", 1L);

        assertThat(contents()).containsExactly("one", "two");
    }

    @Test
    void aBashLogKeepsItsOutputAsItIs() throws Exception {
        poll("a\r\n");

        assertThat(contents()).containsExactly("a\r");
    }

    @Test
    void blankLinesAtTheEndOfTheOutputAreNotStored() throws Exception {
        poll("a\n\nb\n\n\n");

        assertThat(contents()).containsExactly("a", "", "b");
    }

    @Test
    void pollingStopsWhenNobodyIsWatching() throws Exception {
        java.util.concurrent.ScheduledFuture<?> future = pretendPolling();
        when(viewers.countByTopicKey("1")).thenReturn(0L);

        ReflectionTestUtils.invokeMethod(poller, "pollOnce", 1L);

        org.mockito.Mockito.verify(future).cancel(false);
        org.mockito.Mockito.verifyNoInteractions(ssh);
    }

    @Test
    void pollingStopsWhenTheApplicationWasDeleted() throws Exception {
        java.util.concurrent.ScheduledFuture<?> future = pretendPolling();
        when(apps.findById(1L)).thenReturn(Optional.empty());

        ReflectionTestUtils.invokeMethod(poller, "pollOnce", 1L);

        org.mockito.Mockito.verify(future).cancel(false);
        org.mockito.Mockito.verifyNoInteractions(ssh);
    }

    @SuppressWarnings("unchecked")
    private java.util.concurrent.ScheduledFuture<?> pretendPolling() {
        java.util.concurrent.ScheduledFuture<?> future = mock(java.util.concurrent.ScheduledFuture.class);
        ((java.util.Map<Long, Object>) ReflectionTestUtils.getField(poller, "activePollers")).put(1L, future);
        return future;
    }
}
