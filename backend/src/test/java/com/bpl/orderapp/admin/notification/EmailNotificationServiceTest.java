package com.bpl.orderapp.admin.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bpl.orderapp.admin.application.Application;
import com.bpl.orderapp.admin.application.ApplicationRepository;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * The exact subject and HTML of every email. The expected pages are in
 * {@code src/test/resources/notification}. No mail is sent: the sender is a stand-in.
 *
 * <p>If you change an email on purpose, delete its expected file, run the test once to write the new
 * one, and review it before committing.
 */
class EmailNotificationServiceTest {

    private static final Path EXPECTED = Path.of("src/test/resources/notification");
    private static final String TIME = "\\d{1,2} \\p{L}{3,4}\\.? \\d{4}, \\d{1,2}:\\d{2}\\s?\\S{2,4} \\(GMT\\+6\\)";

    private final JavaMailSender sender = mock(JavaMailSender.class);
    private final NotificationRecipientResolver recipients = mock(NotificationRecipientResolver.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final EmailNotificationService service =
            new EmailNotificationService(sender, "watchtower@example.invalid", recipients, applications);
    private final List<MimeMessage> sent = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(sender.createMimeMessage()).thenAnswer(i -> new MimeMessage(Session.getInstance(new Properties())));
        Mockito.doAnswer(i -> sent.add(i.getArgument(0))).when(sender).send(any(MimeMessage.class));
        when(recipients.resolveForApplication(1L)).thenReturn(Set.of("ops@example.invalid"));
        when(applications.findById(1L)).thenReturn(Optional.of(new Application()));
    }

    private static String timeMasked(String text) {
        return text.replaceAll(TIME, "<time>");
    }

    private void assertOneMail(String subject, String expectedFile) throws Exception {
        assertThat(sent).hasSize(1);
        MimeMessage mail = sent.get(0);
        assertThat(mail.getSubject()).isEqualTo(subject);
        assertThat(mail.getRecipients(Message.RecipientType.TO)[0]).hasToString("ops@example.invalid");
        assertThat(mail.getFrom()[0]).hasToString("watchtower@example.invalid");
        assertMatchesFile(timeMasked((String) mail.getContent()), expectedFile);
    }

    private static void assertMatchesFile(String html, String name) throws IOException {
        Path file = EXPECTED.resolve(name);
        if (Files.notExists(file)) {
            Files.createDirectories(EXPECTED);
            Files.writeString(file, html + "\n", StandardCharsets.UTF_8);
            fail("Wrote the missing expected file " + file + ". Review it, then run the test again.");
        }
        assertThat(html)
                .isEqualTo(Files.readString(file, StandardCharsets.UTF_8).stripTrailing());
    }

    private void send(LifecycleEventType event, String flapNote) {
        service.notifyLifecycleEvent(1L, "Orders <API> & Co", event, "alice", "ADMIN", flapNote);
    }

    @Test
    void startedFromTheDashboard() throws Exception {
        send(LifecycleEventType.STARTED_VIA_DASHBOARD, null);

        assertOneMail("Watchtower: Orders <API> & Co started", "started.html");
    }

    @Test
    void stoppedFromTheDashboard() throws Exception {
        send(LifecycleEventType.STOPPED_VIA_DASHBOARD, null);

        assertOneMail("Watchtower: Orders <API> & Co stopped", "stopped.html");
    }

    @Test
    void cameOnlineOutsideTheDashboard() throws Exception {
        send(LifecycleEventType.EXTERNAL_ONLINE, null);

        assertOneMail(
                "⚠️ Watchtower ALERT: Orders <API> & Co came online outside the dashboard", "external-online.html");
    }

    @Test
    void wentOfflineAfterFlapping() throws Exception {
        send(LifecycleEventType.EXTERNAL_OFFLINE, "It was <flapping> & is now stable.");

        assertOneMail(
                "⚠️ Watchtower ALERT: Orders <API> & Co went offline outside the dashboard",
                "external-offline-flapping.html");
    }

    @Test
    void aCustomMessageReplacesTheHeadlineAndItsPlaceholdersAreFilled() throws Exception {
        Application application = new Application();
        application.setEmailStartMessage("<b>{appName}</b> & {actor} ({role}) at {timestamp}");
        when(applications.findById(1L)).thenReturn(Optional.of(application));

        send(LifecycleEventType.STARTED_VIA_DASHBOARD, null);

        assertOneMail("Watchtower: Orders <API> & Co started", "started-custom.html");
    }

    @Test
    void eachEventReadsItsOwnCustomMessage() throws Exception {
        Application application = new Application();
        application.setEmailStartMessage("custom start");
        application.setEmailStopMessage("custom stop");
        application.setEmailExternalOnlineMessage("custom online");
        application.setEmailExternalOfflineMessage("custom offline");
        when(applications.findById(1L)).thenReturn(Optional.of(application));
        List<String> expected = List.of("custom start", "custom stop", "custom online", "custom offline");

        for (LifecycleEventType event : LifecycleEventType.values()) {
            send(event, null);
        }

        for (int i = 0; i < expected.size(); i++) {
            assertThat((String) sent.get(i).getContent()).contains(expected.get(i));
        }
    }

    @Test
    void aFailedLookupOfTheCustomMessageFallsBackToTheDefaultText() throws Exception {
        when(applications.findById(1L)).thenThrow(new IllegalStateException("database busy"));

        send(LifecycleEventType.STARTED_VIA_DASHBOARD, null);

        assertOneMail("Watchtower: Orders <API> & Co started", "started.html");
    }

    @Test
    void nothingIsSentWithoutRecipients() {
        when(recipients.resolveForApplication(1L)).thenReturn(Set.of());

        send(LifecycleEventType.STARTED_VIA_DASHBOARD, null);

        assertThat(sent).isEmpty();
    }

    @Test
    void oneFailingRecipientDoesNotStopTheOthers() {
        when(recipients.resolveForApplication(1L))
                .thenReturn(new LinkedHashSet<>(List.of("broken@example.invalid", "ops@example.invalid")));
        Mockito.doThrow(new MailSendException("refused"))
                .doAnswer(i -> sent.add(i.getArgument(0)))
                .when(sender)
                .send(any(MimeMessage.class));

        send(LifecycleEventType.STARTED_VIA_DASHBOARD, null);

        assertThat(sent).hasSize(1);
    }

    @Test
    void theAdminAlert() throws Exception {
        when(recipients.resolveAdminEmails()).thenReturn(Set.of("ops@example.invalid"));

        service.sendAdminAlert("Something <failed>", "Reason: a & b");

        assertOneMail("Something <failed>", "admin-alert.html");
    }
}
