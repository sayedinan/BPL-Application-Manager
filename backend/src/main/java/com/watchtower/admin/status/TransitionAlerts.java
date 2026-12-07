package com.watchtower.admin.status;

import com.watchtower.admin.application.ApplicationRepository;
import com.watchtower.admin.audit.AuditLogReader;
import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.maintenance.ApplicationMaintenanceRepository;
import com.watchtower.admin.notification.LifecycleEventType;
import com.watchtower.admin.notification.Notifier;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What happens after a status change has been saved: the audit row and the alert. Used only by
 * {@link StatusPollingOrchestrator}, which creates it.
 *
 * <p>Both methods are best-effort and never throw: an audit or notification failure is logged and must
 * not affect the status handling that called them. The audit row says who caused the change (using
 * {@link DashboardActions}); the alert is sent only for changes made outside the dashboard, held back
 * during a maintenance window, and limited by {@link FlapDetector}.
 */
class TransitionAlerts {

    private static final Logger log = LoggerFactory.getLogger(TransitionAlerts.class);

    private final DashboardActions dashboardActions;
    private final AuditWriter auditWriter;
    // Every bean implementing Notifier — empty if neither email nor SMS is configured.
    private final List<Notifier> notifiers;
    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusStreakRepository streakRepository;
    private final ApplicationMaintenanceRepository maintenanceRepository;
    private final AuditLogReader auditLogReader;
    private final FlapDetector flapDetector = new FlapDetector();
    // When the held-back alert of each application was sent. Kept in memory: after a restart a second
    // window on the same offline stretch could send it once more.
    private final Map<Long, Instant> heldBackAlertSentAt = new ConcurrentHashMap<>();

    TransitionAlerts(
            DashboardActions dashboardActions,
            AuditWriter auditWriter,
            List<Notifier> notifiers,
            ApplicationRepository applicationRepository,
            ApplicationStatusStreakRepository streakRepository,
            ApplicationMaintenanceRepository maintenanceRepository,
            AuditLogReader auditLogReader) {
        this.dashboardActions = dashboardActions;
        this.auditWriter = auditWriter;
        this.notifiers = notifiers;
        this.applicationRepository = applicationRepository;
        this.streakRepository = streakRepository;
        this.maintenanceRepository = maintenanceRepository;
        this.auditLogReader = auditLogReader;
    }

    // One audit row per detected flip. If a web-app action for this
    // application is pending AND its expected state matches what was observed,
    // the flip is attributed to that user. Anything else (terminal, crash,
    // docker restart, reboot) is recorded as system/EXTERNAL.
    void writeTransitionAudit(Long applicationId, boolean observedOnline, String detectedBy) {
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
            Map<String, Object> detail = new HashMap<>();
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

    /**
     * Called when a maintenance window closes. If the application is still
     * offline, its alert was held back while the window was open and no
     * later transition will ever trigger it, so it is sent now.
     */
    void notifyIfStillOffline(Long applicationId) {
        if (streakRepository.isOnline(applicationId)) {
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

    private boolean isInMaintenance(Long applicationId) {
        return maintenanceRepository.isOpen(applicationId, Instant.now());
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
