package com.bpl.orderapp.admin.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * What happens when an application is found online or offline: what is saved, sent to browsers,
 * audited and alerted. The test moves the clock itself, so rules about minutes are checked at once.
 */
class StatusReconcileTest {

    private static final long ID = 1L;
    private static final Instant START = Instant.parse("2026-12-01T10:00:00Z");
    private static final String FLAP_NOTE = "(This application was flapping between online/offline states recently "
            + "— this reflects its current, now-stabilized state. See the Audit Log for the "
            + "full transition history during that period.)";

    private final HealthCheckService health = mock(HealthCheckService.class);
    private final WebSocketBroadcast broadcast = mock(WebSocketBroadcast.class);
    private final LogPollingOrchestrator logPolling = mock(LogPollingOrchestrator.class);
    private final AuditWriter audit = mock(AuditWriter.class);
    private final Notifier notifier = mock(Notifier.class);
    private final Notifier secondNotifier = mock(Notifier.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final ApplicationStatusStreakRepository streaks = mock(ApplicationStatusStreakRepository.class);
    private final ApplicationStatusTransitionRepository transitions = mock(ApplicationStatusTransitionRepository.class);
    private final ApplicationMaintenanceRepository maintenance = mock(ApplicationMaintenanceRepository.class);
    private final AuditLogReader auditReader = mock(AuditLogReader.class);

    /** The stored current state; null while there is none yet. */
    private ApplicationStatusStreak stored;

    private final List<ApplicationStatusTransition> history = new ArrayList<>();

    private StatusPollingOrchestrator poller;
    private MockedStatic<Instant> clock;
    private long secondsFromStart;

    @BeforeEach
    void setUp() {
        when(applications.findNameById(ID)).thenReturn(Optional.of("Orders"));
        when(streaks.findById(ID)).thenAnswer(i -> Optional.ofNullable(stored));
        when(streaks.isOnline(ID)).thenAnswer(i -> stored != null && stored.isOnline());
        when(streaks.save(any())).thenAnswer(i -> stored = i.getArgument(0));
        when(transitions.save(any())).thenAnswer(i -> {
            history.add(i.getArgument(0));
            return i.getArgument(0);
        });
        poller = new StatusPollingOrchestrator(
                broadcast,
                logPolling,
                audit,
                List.of(notifier, secondNotifier),
                health,
                applications,
                streaks,
                transitions,
                maintenance,
                auditReader,
                mock(PlatformTransactionManager.class));
        stored = new ApplicationStatusStreak(ID, false, START);

        long base = START.toEpochMilli();
        clock = Mockito.mockStatic(Instant.class, Mockito.CALLS_REAL_METHODS);
        clock.when(Instant::now).thenAnswer(i -> Instant.ofEpochMilli(base + secondsFromStart * 1000));
    }

    @AfterEach
    void tearDown() {
        clock.close();
        poller.shutdownSchedulers();
    }

    private boolean observe(HealthDecision decision) {
        when(health.check(ID, true)).thenReturn(decision);
        return poller.checkNow(ID);
    }

    /** A change at the given moment, in seconds after the start of the test. */
    private void changeAt(long seconds, boolean online) {
        secondsFromStart = seconds;
        observe(online ? HealthDecision.ONLINE : HealthDecision.OFFLINE);
    }

    private void verifyAudited(String action, Map<String, Object> detail) {
        verify(audit).write(action, "system", "SYSTEM", ID, "Orders", null, detail, "SUCCESS");
    }

    private void verifyAlerted(Notifier channel, LifecycleEventType type, String note) {
        verify(channel).notifyLifecycleEvent(ID, "Orders", type, null, null, note);
    }

    private int alertCount() {
        return (int) Mockito.mockingDetails(notifier).getInvocations().size();
    }

    @Test
    void anOutsideChangeIsSavedSentAuditedAndAlerted() {
        assertThat(observe(HealthDecision.ONLINE)).isTrue();

        assertThat(stored.isOnline()).isTrue();
        assertThat(stored.getStreakStartedAt()).isEqualTo(START);
        assertThat(history).hasSize(1);
        verify(broadcast).broadcastStatus(ID, true, START.toString());
        verifyAudited("APPLICATION_ONLINE", Map.of("source", "EXTERNAL", "detectedBy", "HEALTH_API"));
        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_ONLINE, null);
        verifyAlerted(secondNotifier, LifecycleEventType.EXTERNAL_ONLINE, null);
        verify(logPolling).onAppOnline(ID);
    }

    @Test
    void goingOfflineStopsLogPolling() {
        stored = new ApplicationStatusStreak(ID, true, START);

        assertThat(observe(HealthDecision.OFFLINE)).isFalse();

        verify(logPolling).stopPolling(ID);
        verifyAudited("APPLICATION_OFFLINE", Map.of("source", "EXTERNAL", "detectedBy", "HEALTH_API"));
        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_OFFLINE, null);
    }

    @Test
    void theSameStateAgainChangesNothing() {
        observe(HealthDecision.OFFLINE);

        assertThat(history).isEmpty();
        verifyNoInteractions(broadcast, audit, notifier, logPolling);
    }

    @Test
    void anAnswerWithNothingNewKeepsTheLastState() {
        stored = new ApplicationStatusStreak(ID, true, START);

        assertThat(observe(HealthDecision.UNCHANGED)).isTrue();
        assertThat(observe(HealthDecision.NOT_CONFIGURED)).isTrue();

        verifyNoInteractions(broadcast, audit, notifier);
    }

    @Test
    void theFirstReadingEverIsNotAChangeToAuditOrAlert() {
        stored = null;

        observe(HealthDecision.ONLINE);

        assertThat(stored.isOnline()).isTrue();
        verify(broadcast).broadcastStatus(ID, true, START.toString());
        verify(logPolling).onAppOnline(ID);
        verifyNoInteractions(audit, notifier);
    }

    @Test
    void aStartFromTheDashboardIsNotAlsoReportedAsAnOutsideChange() {
        poller.expectAction(ID, "alice", "ADMIN", true);

        observe(HealthDecision.ONLINE);

        verifyNoInteractions(audit, notifier);
    }

    @Test
    void theOppositeOfTheExpectedStateIsAnOutsideChange() {
        stored = new ApplicationStatusStreak(ID, true, START);
        poller.expectAction(ID, "alice", "ADMIN", true);

        observe(HealthDecision.OFFLINE);

        verifyAudited("APPLICATION_OFFLINE", Map.of("source", "EXTERNAL", "detectedBy", "HEALTH_API"));
        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_OFFLINE, null);
    }

    @Test
    void aClearedActionNoLongerExplainsAChange() {
        poller.expectAction(ID, "alice", "ADMIN", true);
        poller.clearExpectedAction(ID);

        observe(HealthDecision.ONLINE);

        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_ONLINE, null);
    }

    @Test
    void aResultArrivingWithinFiveMinutesAfterGivingUpIsCreditedToTheDashboard() {
        poller.expectAction(ID, "alice", "ADMIN", true);
        poller.awaitLateResult(ID);

        changeAt(300, true);

        verifyAudited(
                "APPLICATION_ONLINE",
                Map.of("source", "DASHBOARD_DELAYED", "requestedBy", "alice", "detectedBy", "HEALTH_API"));
        verifyNoInteractions(notifier);
    }

    @Test
    void aLaterResultIsAnOutsideChange() {
        poller.expectAction(ID, "alice", "ADMIN", true);
        poller.awaitLateResult(ID);

        changeAt(301, true);

        verifyAudited("APPLICATION_ONLINE", Map.of("source", "EXTERNAL", "detectedBy", "HEALTH_API"));
        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_ONLINE, null);
    }

    @Test
    void aLateResultIsUsedOnlyOnce() {
        poller.expectAction(ID, "alice", "ADMIN", true);
        poller.awaitLateResult(ID);
        changeAt(10, true);

        changeAt(100, false);
        changeAt(200, true);

        verifyAudited(
                "APPLICATION_ONLINE",
                Map.of("source", "DASHBOARD_DELAYED", "requestedBy", "alice", "detectedBy", "HEALTH_API"));
        verifyAudited("APPLICATION_ONLINE", Map.of("source", "EXTERNAL", "detectedBy", "HEALTH_API"));
    }

    @Test
    void duringMaintenanceAChangeIsAuditedButNotAlerted() {
        when(maintenance.isOpen(eq(ID), any())).thenReturn(true);

        observe(HealthDecision.ONLINE);

        verifyAudited(
                "APPLICATION_ONLINE", Map.of("source", "EXTERNAL", "detectedBy", "HEALTH_API", "maintenance", true));
        verifyNoInteractions(notifier);
    }

    @Test
    void afterMaintenanceAnAlertIsSentIfItWasHeldBackAndTheApplicationIsStillOffline() {
        when(auditReader.offlineAlertWasHeldBack(ID, START)).thenReturn(true);

        poller.notifyIfStillOffline(ID);

        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_OFFLINE, null);
    }

    @Test
    void aSecondWindowOnTheSameOfflineStretchDoesNotAlertAgain() {
        // The held-back change is found only when looking from the start of the offline stretch.
        when(auditReader.offlineAlertWasHeldBack(ID, START)).thenReturn(true);
        secondsFromStart = 300; // the first window closes five minutes in
        poller.notifyIfStillOffline(ID);
        assertThat(alertCount()).isEqualTo(1);

        secondsFromStart = 600; // a second window closes ten minutes later
        poller.notifyIfStillOffline(ID);

        assertThat(alertCount()).isEqualTo(1);
    }

    @Test
    void afterMaintenanceNoAlertIsSentIfItCameBackOnline() {
        when(auditReader.offlineAlertWasHeldBack(ID, START)).thenReturn(true);
        stored = new ApplicationStatusStreak(ID, true, START);

        poller.notifyIfStillOffline(ID);

        verifyNoInteractions(notifier);
    }

    /** It was already offline when the window opened, or someone stopped it from the dashboard. */
    @Test
    void afterMaintenanceNoAlertIsSentIfNothingWasHeldBack() {
        when(auditReader.offlineAlertWasHeldBack(ID, START)).thenReturn(false);

        poller.notifyIfStillOffline(ID);

        verifyNoInteractions(notifier);
    }

    @Test
    void theHeldBackAlertIsLookedForSinceTheCurrentOfflineStretchBegan() {
        Instant offlineSince = START.plusSeconds(500);
        stored = new ApplicationStatusStreak(ID, false, offlineSince);
        when(auditReader.offlineAlertWasHeldBack(ID, offlineSince)).thenReturn(true);

        poller.notifyIfStillOffline(ID);

        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_OFFLINE, null);
    }

    @Test
    void theThirdChangeWithinTwoMinutesStopsTheAlertsButNotTheAudit() {
        changeAt(0, true);
        changeAt(60, false);
        changeAt(120, true);
        changeAt(130, false);

        assertThat(alertCount()).isEqualTo(2);
        assertThat(history).hasSize(4);
        verify(audit, Mockito.times(4))
                .write(anyString(), anyString(), anyString(), anyLong(), anyString(), isNull(), any(), anyString());
    }

    @Test
    void changesMoreThanTwoMinutesApartAreNotFlapping() {
        changeAt(0, true);
        changeAt(60, false);
        changeAt(121, true);

        assertThat(alertCount()).isEqualTo(3);
    }

    @Test
    void alertsResumeWithANoteOnceThingsHaveSettled() {
        changeAt(0, true);
        changeAt(10, false);
        changeAt(20, true);
        assertThat(alertCount()).isEqualTo(2);

        changeAt(400, false);

        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_OFFLINE, FLAP_NOTE);

        Mockito.clearInvocations(notifier);
        changeAt(900, true);
        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_ONLINE, null);
    }

    @Test
    void aChangeSoonAfterAFlapStaysSilentEvenBelowTheCount() {
        changeAt(0, true);
        changeAt(10, false);
        changeAt(100, true); // third within two minutes
        assertThat(alertCount()).isEqualTo(2);

        changeAt(135, false); // only two left in the window, but 35 seconds after the last

        assertThat(alertCount()).isEqualTo(2);

        changeAt(400, true);
        assertThat(alertCount()).isEqualTo(3);
        verifyAlerted(notifier, LifecycleEventType.EXTERNAL_ONLINE, FLAP_NOTE);
    }

    @Test
    void aFailingChannelDoesNotStopTheOtherOrTheChange() {
        doThrow(new IllegalStateException("mail down"))
                .when(notifier)
                .notifyLifecycleEvent(anyLong(), anyString(), any(), any(), any(), any());

        observe(HealthDecision.ONLINE);

        verifyAlerted(secondNotifier, LifecycleEventType.EXTERNAL_ONLINE, null);
        verify(logPolling).onAppOnline(ID);
    }

    @Test
    void aFailingAuditWriteSkipsTheAlertButNotTheChange() {
        doThrow(new IllegalStateException("database busy"))
                .when(audit)
                .write(anyString(), anyString(), anyString(), anyLong(), anyString(), isNull(), any(), anyString());

        assertThat(observe(HealthDecision.ONLINE)).isTrue();

        verifyNoInteractions(notifier);
        verify(logPolling).onAppOnline(ID);
    }

    @Test
    void aDeletedApplicationIsNotAudited() {
        when(applications.findNameById(ID)).thenReturn(Optional.empty());

        observe(HealthDecision.ONLINE);

        verifyNoInteractions(audit, notifier);
    }

    @Test
    void scheduledChecksSkipAnApplicationWhileItsScriptRuns() {
        poller.pauseFor(ID);
        ReflectionTestUtils.invokeMethod(poller, "pollOnce", ID);
        verify(health, never()).check(anyLong(), anyBoolean());

        poller.resumeFor(ID);
        when(health.check(ID, false)).thenReturn(HealthDecision.UNCHANGED);
        ReflectionTestUtils.invokeMethod(poller, "pollOnce", ID);

        verify(health).check(ID, false);
    }
}
