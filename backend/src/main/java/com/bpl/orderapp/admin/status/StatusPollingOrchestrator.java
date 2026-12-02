package com.bpl.orderapp.admin.status;

import com.bpl.orderapp.admin.application.ApplicationRepository;
import com.bpl.orderapp.admin.audit.AuditLogReader;
import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.health.HealthCheckService;
import com.bpl.orderapp.admin.health.HealthDecision;
import com.bpl.orderapp.admin.log.LogPollingOrchestrator;
import com.bpl.orderapp.admin.maintenance.ApplicationMaintenanceRepository;
import com.bpl.orderapp.admin.notification.LifecycleEventType;
import com.bpl.orderapp.admin.notification.Notifier;
import com.bpl.orderapp.admin.websocket.WebSocketBroadcast;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Decides whether each application is online, and reacts when that changes.
 *
 * <p>Status is measured, never remembered from the last Start or Stop button. Every application is
 * checked every 3 seconds, whatever its last state, because it can change without the dashboard: it can
 * crash, or someone can start it in a terminal. {@link HealthCheckService} decides what a health answer
 * means and when the health endpoint is really due.
 *
 * <p>On a change, in this order: save the history row and current state together; tell browsers; audit
 * (not for the very first reading); alert if it happened outside the dashboard (held back while a
 * maintenance window is open, and silenced while the application is flapping); start or stop log
 * polling.
 *
 * <p>During a start or stop the controller calls, in order, {@link #expectAction}, {@link #pauseFor},
 * runs the script, {@link #resumeFor}, then waits using {@link #checkNow}. It ends with
 * {@link #clearExpectedAction}, or {@link #awaitLateResult} if the new state never showed up. See
 * {@link DashboardActions}. Alerts for repeated switching are limited by {@link FlapDetector}.
 */
@Component
public class StatusPollingOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(StatusPollingOrchestrator.class);

    // Hardcoded per STATUS-REDESIGN.md §2 — health endpoint polling interval.
    private static final int STATUS_POLL_INTERVAL_SECONDS = 3;

    // Health checks wait on the network (up to ~11 s each when an application
    // is down or slow), so they get their own threads: a few dead applications
    // must not make the SSH checks of every other application late.
    private static final int HEALTH_POLL_THREADS = 8;

    private final WebSocketBroadcast broadcast;
    private final TransactionTemplate transaction;
    private final LogPollingOrchestrator logPollingOrchestrator;
    private final ThreadPoolTaskScheduler healthScheduler;

    @jakarta.annotation.PreDestroy
    public void shutdownSchedulers() {
        healthScheduler.shutdown();
    }

    private final AuditWriter auditWriter;
    // Spring auto-injects every bean implementing Notifier — empty
    // list if neither email nor SMS is configured, one entry if only
    // one is, two if both are. See NotificationConfig.
    private final List<Notifier> notifiers;
    private final HealthCheckService healthCheckService;
    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusStreakRepository streakRepository;
    private final ApplicationStatusTransitionRepository transitionRepository;
    private final ApplicationMaintenanceRepository maintenanceRepository;
    private final AuditLogReader auditLogReader;
    // When the held-back alert of each application was sent. Kept in memory: after a restart a second
    // window on the same offline stretch could send it once more.
    private final Map<Long, Instant> heldBackAlertSentAt = new ConcurrentHashMap<>();

    private final FlapDetector flapDetector = new FlapDetector();

    private final ConcurrentHashMap<Long, ScheduledFuture<?>> activePollers = new ConcurrentHashMap<>();

    // Set while a start/stop script is executing for an application, so
    // this poller's tick skips it rather than racing the in-flight
    // action. Cleared unconditionally when the action finishes (success
    // or failure). Not persisted — a mid-flight action wouldn't survive
    // a backend restart either, so "not paused" is the right default
    // after one.
    private final Set<Long> actionInProgress = ConcurrentHashMap.newKeySet();

    public StatusPollingOrchestrator(
            WebSocketBroadcast broadcast,
            LogPollingOrchestrator logPollingOrchestrator,
            AuditWriter auditWriter,
            List<Notifier> notifiers,
            HealthCheckService healthCheckService,
            ApplicationRepository applicationRepository,
            ApplicationStatusStreakRepository streakRepository,
            ApplicationStatusTransitionRepository transitionRepository,
            ApplicationMaintenanceRepository maintenanceRepository,
            AuditLogReader auditLogReader,
            PlatformTransactionManager transactionManager) {
        this.transaction = new TransactionTemplate(transactionManager);
        this.auditLogReader = auditLogReader;
        this.maintenanceRepository = maintenanceRepository;
        this.streakRepository = streakRepository;
        this.transitionRepository = transitionRepository;
        this.auditWriter = auditWriter;
        this.broadcast = broadcast;
        this.logPollingOrchestrator = logPollingOrchestrator;
        this.notifiers = notifiers;
        this.healthCheckService = healthCheckService;
        this.applicationRepository = applicationRepository;
        this.healthScheduler = new ThreadPoolTaskScheduler();
        this.healthScheduler.setPoolSize(HEALTH_POLL_THREADS);
        this.healthScheduler.setThreadNamePrefix("health-poller-");
        // A check in progress finishes before the database is closed under it.
        this.healthScheduler.setWaitForTasksToCompleteOnShutdown(true);
        this.healthScheduler.setAwaitTerminationSeconds(15);
        this.healthScheduler.initialize();
    }

    // Every application gets a poller, always — the "always-on" half of
    // two-way reconciliation (STATUS-REDESIGN.md §2), unlike the log
    // poller which only runs while online.
    @PostConstruct
    public void startPollersForAllApplications() {
        List<Long> ids = applicationRepository.findAllIds();
        for (Long id : ids) {
            ensureStreakRow(id);
            startPolling(id);
        }
    }

    public synchronized void startPolling(Long applicationId) {
        stopPolling(applicationId);
        ScheduledFuture<?> future = healthScheduler.scheduleAtFixedRate(
                () -> pollOnce(applicationId), Instant.now(), Duration.ofSeconds(STATUS_POLL_INTERVAL_SECONDS));
        activePollers.put(applicationId, future);
        log.info(
                "Started status poller for application id={} (interval={}s)",
                applicationId,
                STATUS_POLL_INTERVAL_SECONDS);
    }

    public synchronized void stopPolling(Long applicationId) {
        ScheduledFuture<?> future = activePollers.remove(applicationId);
        if (future != null) {
            future.cancel(false);
            log.info("Stopped status poller for application id={}", applicationId);
        }
    }

    // Called by ApplicationController immediately before running a
    // start/stop script, so this poller's next tick(s) skip this
    // application until the action completes.
    public void pauseFor(Long applicationId) {
        actionInProgress.add(applicationId);
    }

    public void resumeFor(Long applicationId) {
        actionInProgress.remove(applicationId);
    }

    private final DashboardActions dashboardActions = new DashboardActions();

    /** Call before running a start or stop script: the change that follows is then credited to this user. */
    public void expectAction(Long applicationId, String username, String role, boolean expectedOnline) {
        dashboardActions.expect(applicationId, username, role, expectedOnline);
    }

    /**
     * The script ran but the new state was not confirmed in time. If it arrives
     * shortly, it was caused from here and must not raise an "outside the
     * dashboard" alert.
     */
    public void awaitLateResult(Long applicationId) {
        dashboardActions.awaitLateResult(applicationId, Instant.now());
    }

    /** Call when the start or stop is finished: confirmed, or its script failed. */
    public void clearExpectedAction(Long applicationId) {
        dashboardActions.clear(applicationId);
    }

    // One audit row per detected flip. If a web-app action for this
    // application is pending AND its expected state matches what was observed,
    // the flip is attributed to that user. Anything else (terminal, crash,
    // docker restart, reboot) is recorded as system/EXTERNAL.
    private void writeTransitionAudit(Long applicationId, boolean observedOnline, String detectedBy) {
        try {
            String name = applicationRepository.findNameById(applicationId).orElse(null);
            if (name == null) {
                return; // application was deleted while the poller was running
            }
            DashboardActions.Cause cause = dashboardActions.explain(applicationId, observedOnline, Instant.now());
            if (cause.source() == DashboardActions.Source.DASHBOARD) {
                return; // START_/STOP_APPLICATION already records who did it
            }
            if (cause.source() == DashboardActions.Source.DASHBOARD_DELAYED) {
                // Only a FAILURE row exists for this action, so record that it took effect.
                auditWriter.write(
                        observedOnline ? "APPLICATION_ONLINE" : "APPLICATION_OFFLINE",
                        "system",
                        "SYSTEM",
                        applicationId,
                        name,
                        null,
                        Map.of(
                                "source",
                                "DASHBOARD_DELAYED",
                                "requestedBy",
                                cause.requestedBy(),
                                "detectedBy",
                                detectedBy),
                        "SUCCESS");
                return;
            }
            java.util.Map<String, Object> detail = new java.util.HashMap<>();
            detail.put("source", "EXTERNAL");
            detail.put("detectedBy", detectedBy);
            boolean inMaintenance = isInMaintenance(applicationId);
            if (inMaintenance) {
                detail.put("maintenance", true);
            }
            auditWriter.write(
                    observedOnline ? "APPLICATION_ONLINE" : "APPLICATION_OFFLINE",
                    "system",
                    "SYSTEM",
                    applicationId,
                    name,
                    null,
                    detail,
                    "SUCCESS");

            // Only changes made outside the dashboard reach this point; the controller sends alerts for
            // its own starts and stops. During maintenance the alert is held back: MaintenanceService
            // sends it if the application is still offline when the window closes.
            if (inMaintenance) {
                log.info("Application id={} is in a maintenance window, alert held back", applicationId);
                return;
            }
            notifyExternalTransition(applicationId, name, observedOnline);
        } catch (Exception e) {
            log.warn("Audit write failed for status transition (application id={})", applicationId, e);
        }
    }

    // Synchronous, on-demand check. Used by ApplicationController's
    // post-action poll-until-confirmed loop (called repeatedly with a
    // short sleep between calls, rather than waiting for the next
    // scheduled tick) and immediately after application creation to get
    // a real first reading instead of defaulting to offline forever.
    public boolean checkNow(Long applicationId) {
        return runCheck(applicationId, true);
    }

    private boolean isInMaintenance(Long applicationId) {
        return maintenanceRepository.isOpen(applicationId, Instant.now());
    }

    /**
     * Called when a maintenance window closes. If the application is still
     * offline, its alert was held back while the window was open and no
     * later transition will ever trigger it, so it is sent now.
     */
    public void notifyIfStillOffline(Long applicationId) {
        if (isOnline(applicationId)) {
            return;
        }
        // Only an outside change to offline during the window had its alert held back. An application
        // that was already offline, or stopped from the dashboard, has nothing to announce.
        Instant offlineSince = streakRepository
                .findById(applicationId)
                .map(ApplicationStatusStreak::getStreakStartedAt)
                .orElse(Instant.EPOCH);
        // Not again for the same change: a later window on the same offline stretch must stay quiet.
        Instant alreadyAlerted = heldBackAlertSentAt.getOrDefault(applicationId, Instant.EPOCH);
        Instant since = offlineSince.isAfter(alreadyAlerted) ? offlineSince : alreadyAlerted;
        if (!auditLogReader.offlineAlertWasHeldBack(applicationId, since)) {
            return;
        }
        heldBackAlertSentAt.put(applicationId, Instant.now());
        applicationRepository
                .findNameById(applicationId)
                .ifPresent(appName -> notifyExternalTransition(applicationId, appName, false));
    }

    // Cheap lookup — no SSH, just the streak pointer's last-known value.
    // This is what GET /applications reads for the dashboard badge.
    public boolean isOnline(Long applicationId) {
        return streakRepository.isOnline(applicationId);
    }

    private void pollOnce(Long applicationId) {
        if (actionInProgress.contains(applicationId)) {
            return;
        }
        runCheck(applicationId, false);
    }

    // One check at a time per application, from the health request to the stored
    // result: otherwise two checks could record the same flip, or apply out of order.
    private final ConcurrentHashMap<Long, ReentrantLock> checkLocks = new ConcurrentHashMap<>();

    private boolean runCheck(Long applicationId, boolean force) {
        ReentrantLock lock = checkLocks.computeIfAbsent(applicationId, id -> new ReentrantLock());
        if (force) {
            lock.lock();
        } else if (!lock.tryLock()) {
            return isOnline(applicationId); // a scheduled tick just waits for the next one
        }
        try {
            return checkAndReconcile(applicationId, force);
        } finally {
            lock.unlock();
        }
    }

    private boolean checkAndReconcile(Long applicationId, boolean force) {
        HealthDecision decision = healthCheckService.check(applicationId, force);
        if (decision == HealthDecision.NOT_CONFIGURED || decision == HealthDecision.UNCHANGED) {
            return isOnline(applicationId); // no health endpoint yet, or nothing new: keep last known state
        }
        boolean healthOnline = decision == HealthDecision.ONLINE;
        reconcile(applicationId, healthOnline, "HEALTH_API");
        return healthOnline;
    }

    private void ensureStreakRow(Long applicationId) {
        if (!streakRepository.existsById(applicationId)) {
            streakRepository.save(new ApplicationStatusStreak(applicationId, false, Instant.now()));
        }
    }

    private void reconcile(Long applicationId, boolean observedOnline, String detectedBy) {
        java.util.Optional<ApplicationStatusStreak> existing = streakRepository.findById(applicationId);
        boolean hadStreakRow = existing.isPresent();
        boolean previousOnline = hadStreakRow && existing.get().isOnline();

        if (hadStreakRow && previousOnline == observedOnline) {
            return; // no change — nothing to record or broadcast
        }

        Instant now = Instant.now();
        // The history row and the current state are stored together or not at all.
        transaction.executeWithoutResult(tx -> {
            transitionRepository.save(new ApplicationStatusTransition(applicationId, observedOnline, now));
            if (hadStreakRow) {
                ApplicationStatusStreak streak = existing.get();
                streak.flipTo(observedOnline, now);
                streakRepository.save(streak);
            } else {
                streakRepository.save(new ApplicationStatusStreak(applicationId, observedOnline, now));
            }
        });

        broadcast.broadcastStatus(applicationId, observedOnline, now.toString());
        log.info("Application id={} transitioned to {}", applicationId, observedOnline ? "ONLINE" : "OFFLINE");

        // First-ever reading (no streak row yet) is an initial state, not a change.
        if (hadStreakRow) {
            writeTransitionAudit(applicationId, observedOnline, detectedBy);
        }

        // The log poller's on/off switch is now driven by this derived
        // signal, not a stored status column (STATUS-REDESIGN.md §5).
        // This also naturally handles boot-time resume: a just-started
        // poller's first check on an already-online application reports
        // online != previousOnline(false, the ensureStreakRow default),
        // so this fires without any special "resume on startup" logic —
        // same "no special-casing needed" pattern already used by the
        // log dedup algorithm.
        if (observedOnline) {
            logPollingOrchestrator.onAppOnline(applicationId);
        } else {
            logPollingOrchestrator.stopPolling(applicationId);
        }
    }

    // Best-effort: notification failures must never affect the
    // transition/audit logic above, which is why this has its own
    // try/catch rather than sharing the caller's.
    private void notifyExternalTransition(Long applicationId, String applicationName, boolean observedOnline) {
        if (notifiers.isEmpty()) {
            return; // neither email nor SMS configured — module inactive
        }

        FlapDetector.Verdict verdict = flapDetector.record(applicationId, Instant.now());
        if (!verdict.alert()) {
            return;
        }

        LifecycleEventType eventType =
                observedOnline ? LifecycleEventType.EXTERNAL_ONLINE : LifecycleEventType.EXTERNAL_OFFLINE;
        for (Notifier notifier : notifiers) {
            try {
                notifier.notifyLifecycleEvent(applicationId, applicationName, eventType, null, null, verdict.note());
            } catch (Exception e) {
                log.warn(
                        "Notification dispatch failed ({}) for application id={}",
                        notifier.getClass().getSimpleName(),
                        applicationId,
                        e);
            }
        }
    }
}
