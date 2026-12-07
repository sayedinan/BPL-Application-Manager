package com.watchtower.admin.log;

import com.watchtower.admin.application.Application;
import com.watchtower.admin.application.ApplicationRepository;
import com.watchtower.admin.application.ScriptCommand;
import com.watchtower.admin.common.SshCredentialCipher;
import com.watchtower.admin.ssh.SshConnection;
import com.watchtower.admin.status.ApplicationStatusStreakRepository;
import com.watchtower.admin.websocket.WebSocketSubscriptionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Reads application logs over SSH: runs each application's log script every few seconds.
 *
 * <p>It polls an application only while that application is online <em>and</em> at least one person has
 * its log open, so no SSH work is done that nobody sees. Two things start and stop it: viewers opening
 * and leaving a log ({@link #onViewerEvent}), and {@code StatusPollingOrchestrator} when an application
 * goes online or offline. After a restart, the first status check starts it again where needed.
 *
 * <p>This class decides when to poll and reports failures. {@link LogLineStore} keeps the lines.
 */
@Component
public class LogPollingOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(LogPollingOrchestrator.class);
    private static final int LOG_POLL_INTERVAL_SECONDS = 5;
    private static final int LOG_SCRIPT_TIMEOUT_MS = 15000;

    /** The failure last written to each application's log, so the same one is not repeated. */
    private final ConcurrentHashMap<Long, String> lastFailure = new ConcurrentHashMap<>();

    private final SshCredentialCipher cipher;
    private final SshConnection sshConnection;
    private final ThreadPoolTaskScheduler scheduler;

    @jakarta.annotation.PreDestroy
    public void shutdownScheduler() {
        scheduler.shutdown();
    }

    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusStreakRepository streakRepository;
    private final LogLineStore lineStore;
    private final WebSocketSubscriptionRepository subscriptionRepository;

    private final ConcurrentHashMap<Long, ScheduledFuture<?>> activePollers = new ConcurrentHashMap<>();

    public LogPollingOrchestrator(
            SshCredentialCipher cipher,
            SshConnection sshConnection,
            ApplicationRepository applicationRepository,
            ApplicationStatusStreakRepository streakRepository,
            LogLineStore lineStore,
            WebSocketSubscriptionRepository subscriptionRepository) {
        this.subscriptionRepository = subscriptionRepository;
        this.lineStore = lineStore;
        this.streakRepository = streakRepository;
        this.cipher = cipher;
        this.sshConnection = sshConnection;
        this.applicationRepository = applicationRepository;
        this.scheduler = new ThreadPoolTaskScheduler();
        this.scheduler.setPoolSize(4);
        this.scheduler.setThreadNamePrefix("log-poller-");
        this.scheduler.setWaitForTasksToCompleteOnShutdown(true);
        this.scheduler.setAwaitTerminationSeconds(15);
        this.scheduler.initialize();
    }

    // synchronized with stopPolling: two callers must not both schedule a poller.
    public synchronized void startPolling(Long applicationId) {
        if (activePollers.containsKey(applicationId)) {
            return; // already running — avoid restarting on every redundant call
        }

        ScheduledFuture<?> future = scheduler.scheduleAtFixedRate(
                () -> pollOnce(applicationId), Instant.now(), Duration.ofSeconds(LOG_POLL_INTERVAL_SECONDS));
        activePollers.put(applicationId, future);
        log.info("Started log poller for application id={} (interval={}s)", applicationId, LOG_POLL_INTERVAL_SECONDS);
    }

    public synchronized void stopPolling(Long applicationId) {
        ScheduledFuture<?> future = activePollers.remove(applicationId);
        if (future != null) {
            future.cancel(false);
            log.info("Stopped log poller for application id={}", applicationId);
        }
    }

    public int viewerCount(Long applicationId) {
        return (int) subscriptionRepository.countByTopicKey(String.valueOf(applicationId));
    }

    private boolean isOnline(Long applicationId) {
        return streakRepository.isOnline(applicationId);
    }

    @EventListener
    public void onViewerEvent(LogViewerEvent event) {
        Long id = event.applicationId();
        if (event.joined()) {
            if (isOnline(id)) startPolling(id);
        } else if (viewerCount(id) == 0) {
            stopPolling(id);
        }
    }

    /** Called by the status poller when an application flips online: poll only if someone is watching. */
    public void onAppOnline(Long applicationId) {
        if (viewerCount(applicationId) > 0) startPolling(applicationId);
    }

    private void pollOnce(Long applicationId) {
        if (viewerCount(applicationId) == 0) {
            stopPolling(applicationId);
            return;
        }
        Optional<Application> found = applicationRepository.findById(applicationId);
        if (found.isEmpty()) {
            stopPolling(applicationId);
            return;
        }
        Application app = found.get();
        // getHostAddress(), not toString(): toString() would give "/10.0.0.5".
        String host = app.getServerIp().getHostAddress();
        int port = app.getSshPort();
        String user = app.getSshUsername();
        String encPass = app.getSshPasswordEnc();
        String fingerprint = app.getSshHostKeyFingerprint();
        String logScript = app.getLogScript();

        SshConnection.SshResult result;
        try {
            String plainPass = cipher.decrypt(encPass);
            com.jcraft.jsch.Session session =
                    sshConnection.connect(host, port, user, plainPass, fingerprint, SshConnection.LOG_PURPOSE);
            ScriptCommand.Run run = ScriptCommand.build(app.getScriptType(), logScript);
            SshConnection.SshResult raw = run.stdin() == null
                    ? sshConnection.runScriptWithTimeout(session, run.command(), LOG_SCRIPT_TIMEOUT_MS)
                    : sshConnection.runScriptWithTimeout(session, run.command(), run.stdin(), LOG_SCRIPT_TIMEOUT_MS);
            result = new SshConnection.SshResult(
                    ScriptCommand.cleanOutput(app.getScriptType(), raw.stdout), raw.exitCode);
        } catch (Exception e) {
            log.warn("Log poll failed for application id={}: {}", applicationId, e.getMessage());
            // The connection may be broken: drop it so the next poll opens a new one.
            sshConnection.invalidateCache(host, port, user, fingerprint, SshConnection.LOG_PURPOSE);
            recordFailure(applicationId, String.valueOf(e.getMessage()));
            return;
        }

        storeResult(applicationId, result);
    }

    // Output is kept even when the script fails. A command like "tail -f" always
    // times out, so a timeout counts as a failure only if no full line arrived.
    private void storeResult(Long applicationId, SshConnection.SshResult result) {
        boolean timedOut = result.exitCode == -1; // SshConnection reports a timeout as -1
        String output = result.stdout;
        if (timedOut) {
            output = output.substring(0, output.lastIndexOf('\n') + 1); // drop a half-written line
        }
        for (String line : lineStore.linesNotYetStored(applicationId, output)) {
            lineStore.append(applicationId, line);
        }
        if (result.exitCode == 0 || (timedOut && !output.isBlank())) {
            lastFailure.remove(applicationId);
        } else {
            recordFailure(
                    applicationId,
                    timedOut
                            ? "the log script did not finish in time"
                            : "the log script exited with code " + result.exitCode);
        }
    }

    // Recorded once per failure: the same one every few seconds would push the
    // real log out of the retained lines.
    private void recordFailure(Long applicationId, String reason) {
        String failure = LogLineStore.FAILURE_PREFIX + reason;
        if (!failure.equals(lastFailure.put(applicationId, failure))) {
            lineStore.append(applicationId, failure);
        }
    }
}
