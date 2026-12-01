package com.bpl.orderapp.admin.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bpl.orderapp.admin.application.Application;
import com.bpl.orderapp.admin.application.ApplicationRepository;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The exact text of every SMS, and what happens when sending fails. No SMS is sent. */
class SmsNotificationServiceTest {

    private static final String NUMBER = "8801000000000";

    private final DurbarSmsClient gateway = mock(DurbarSmsClient.class);
    private final SmsSendLogRepository sendLog = mock(SmsSendLogRepository.class);
    private final NotificationRecipientResolver recipients = mock(NotificationRecipientResolver.class);
    private final EmailNotificationService email = mock(EmailNotificationService.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final SmsNotificationService service =
            new SmsNotificationService(gateway, sendLog, recipients, Optional.of(email), applications);

    @BeforeEach
    void setUp() {
        when(recipients.resolvePhoneNumbersForApplication(1L)).thenReturn(Set.of(NUMBER));
        when(applications.findById(1L)).thenReturn(Optional.of(new Application()));
        when(gateway.send(anyString(), anyString())).thenReturn(new DurbarSmsClient.SmsSendResult(false, "id-1", "ok"));
    }

    private String textFor(LifecycleEventType event, String flapNote) {
        service.notifyLifecycleEvent(1L, "Orders", event, "alice", "ADMIN", flapNote);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(gateway, org.mockito.Mockito.atLeastOnce())
                .send(org.mockito.ArgumentMatchers.eq(NUMBER), text.capture());
        return text.getValue();
    }

    @Test
    void theDefaultTextOfEachEvent() {
        assertThat(textFor(LifecycleEventType.STARTED_VIA_DASHBOARD, null))
                .isEqualTo("WT: Orders started via dashboard by alice (ADMIN).");
        assertThat(textFor(LifecycleEventType.STOPPED_VIA_DASHBOARD, null))
                .isEqualTo("WT: Orders stopped via dashboard by alice (ADMIN).");
        assertThat(textFor(LifecycleEventType.EXTERNAL_ONLINE, null))
                .isEqualTo("WT ALERT: Orders came online OUTSIDE the dashboard. Please verify.");
        assertThat(textFor(LifecycleEventType.EXTERNAL_OFFLINE, null))
                .isEqualTo("WT ALERT: Orders went offline OUTSIDE the dashboard. Please investigate.");
    }

    @Test
    void aFlapNoteAddsAShortSentence() {
        assertThat(textFor(LifecycleEventType.EXTERNAL_ONLINE, "a long explanation"))
                .isEqualTo("WT ALERT: Orders came online OUTSIDE the dashboard. Please verify."
                        + " (Was flapping, now stabilized.)");
    }

    @Test
    void aCustomMessageIsUsedForItsEventWithoutTheFlapSentence() {
        Application application = new Application();
        application.setSmsStartMessage("start {appName}/{actor}/{role}");
        application.setSmsStopMessage("stop {appName}");
        application.setSmsExternalOnlineMessage("online {actor} {role}");
        application.setSmsExternalOfflineMessage("offline <&> {appName}");
        when(applications.findById(1L)).thenReturn(Optional.of(application));

        assertThat(textFor(LifecycleEventType.STARTED_VIA_DASHBOARD, null)).isEqualTo("start Orders/alice/ADMIN");
        assertThat(textFor(LifecycleEventType.STOPPED_VIA_DASHBOARD, null)).isEqualTo("stop Orders");
        assertThat(textFor(LifecycleEventType.EXTERNAL_ONLINE, null)).isEqualTo("online alice ADMIN");
        assertThat(textFor(LifecycleEventType.EXTERNAL_OFFLINE, "flap")).isEqualTo("offline <&> Orders");
    }

    @Test
    void aLongMessageIsCutToOneSms() {
        Application application = new Application();
        application.setSmsStartMessage("x".repeat(155) + "{appName}");
        when(applications.findById(1L)).thenReturn(Optional.of(application));

        assertThat(textFor(LifecycleEventType.STARTED_VIA_DASHBOARD, null)).isEqualTo("x".repeat(155) + "Or...");
    }

    @Test
    void aFailedLookupOfTheCustomMessageFallsBackToTheDefaultText() {
        when(applications.findById(1L)).thenThrow(new IllegalStateException("database busy"));

        assertThat(textFor(LifecycleEventType.STOPPED_VIA_DASHBOARD, null))
                .isEqualTo("WT: Orders stopped via dashboard by alice (ADMIN).");
    }

    @Test
    void everyAttemptIsRecordedAndASuccessRaisesNoAlert() {
        textFor(LifecycleEventType.STARTED_VIA_DASHBOARD, null);

        ArgumentCaptor<SmsSendLog> row = ArgumentCaptor.forClass(SmsSendLog.class);
        verify(sendLog).save(row.capture());
        assertThat(row.getValue().getRecipientPhoneNumber()).isEqualTo(NUMBER);
        assertThat(row.getValue().getEventType()).isEqualTo("STARTED_VIA_DASHBOARD");
        assertThat(row.getValue().isError()).isFalse();
        verify(email, never()).sendAdminAlert(anyString(), anyString());
    }

    @Test
    void aFailureIsRecordedAndEmailedToAdminsEvenIfRecordingFails() {
        when(gateway.send(anyString(), anyString())).thenThrow(new IllegalStateException("boom"));
        when(sendLog.save(any())).thenThrow(new IllegalStateException("database busy"));

        service.notifyLifecycleEvent(1L, "Orders", LifecycleEventType.EXTERNAL_OFFLINE, null, null, null);

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(email)
                .sendAdminAlert(
                        org.mockito.ArgumentMatchers.eq("⚠️ Watchtower ALERT: SMS delivery failed"), body.capture());
        assertThat(body.getValue())
                .startsWith("An SMS notification (EXTERNAL_OFFLINE) to " + NUMBER
                        + " failed to send via Durbar. Reason: Unexpected error: boom. Detected at ")
                .endsWith(" (GMT+6).");
    }

    @Test
    void nothingIsSentWithoutRecipients() {
        when(recipients.resolvePhoneNumbersForApplication(1L)).thenReturn(Set.of());

        service.notifyLifecycleEvent(1L, "Orders", LifecycleEventType.EXTERNAL_OFFLINE, null, null, null);

        verify(gateway, never()).send(anyString(), anyString());
    }
}
