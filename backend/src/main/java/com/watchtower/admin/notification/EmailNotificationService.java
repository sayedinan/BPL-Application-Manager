package com.watchtower.admin.notification;

import com.watchtower.admin.application.Application;
import com.watchtower.admin.application.ApplicationRepository;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.time.Instant;
import java.util.Set;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;

/**
 * Sends lifecycle and admin alert emails. It exists only when {@code spring.mail.username} is set (see
 * {@link NotificationConfig}).
 *
 * <p>Its public methods are {@code @Async}, so Spring runs them in the background and a slow mail
 * server does not hold up the caller ({@code WatchtowerApplication} enables this). It works only when
 * they are called from another class: a call from inside this class would run in the caller's thread.
 *
 * <p>A failure to send is logged and never thrown. The layout is in {@link EmailHtmlTemplate}.
 */
public class EmailNotificationService implements Notifier, PasswordResetMailer {

    private static final Logger log = LoggerFactory.getLogger(EmailNotificationService.class);

    private final JavaMailSender mailSender;
    private final String fromAddress;
    private final NotificationRecipientResolver recipientResolver;
    private final CustomMessageLookup customMessages;

    public EmailNotificationService(
            JavaMailSender mailSender,
            String fromAddress,
            NotificationRecipientResolver recipientResolver,
            ApplicationRepository applicationRepository) {
        this.mailSender = mailSender;
        this.fromAddress = fromAddress;
        this.recipientResolver = recipientResolver;
        this.customMessages = new CustomMessageLookup(applicationRepository);
    }

    /**
     * @param actorUsername null for EXTERNAL_ONLINE/EXTERNAL_OFFLINE (no logged-in actor exists)
     * @param actorRole null for the same two cases
     * @param flapNote optional extra sentence appended to the body (used when a
     *                 flapping application has just stabilized); null for the normal case
     */
    @Async
    @Override
    public void notifyLifecycleEvent(
            Long applicationId,
            String appName,
            LifecycleEventType eventType,
            String actorUsername,
            String actorRole,
            String flapNote) {
        Set<String> recipients = recipientResolver.resolveForApplication(applicationId);
        if (recipients.isEmpty()) {
            return;
        }
        String timestamp = NotificationTimeFormatter.format(Instant.now());
        String customMessage = customMessages.find(applicationId, eventType, customMessageField(eventType));
        String subject;
        String headline;
        String detailRows;
        boolean urgent;

        switch (eventType) {
            case STARTED_VIA_DASHBOARD -> {
                subject = "Watchtower: " + appName + " started";
                headline = appName + " was started";
                urgent = false;
                detailRows = dashboardRows(appName, "Started", actorUsername, actorRole, timestamp);
            }
            case STOPPED_VIA_DASHBOARD -> {
                subject = "Watchtower: " + appName + " stopped";
                headline = appName + " was stopped";
                urgent = false;
                detailRows = dashboardRows(appName, "Stopped", actorUsername, actorRole, timestamp);
            }
            case EXTERNAL_ONLINE -> {
                subject = "⚠️ Watchtower ALERT: " + appName + " came online outside the dashboard";
                headline = appName + " came online WITHOUT being started from the dashboard";
                urgent = true;
                detailRows =
                        outsideRows(appName, "Crash recovery, or someone started it directly on the server", timestamp);
            }
            case EXTERNAL_OFFLINE -> {
                subject = "⚠️ Watchtower ALERT: " + appName + " went offline outside the dashboard";
                headline = appName + " went offline WITHOUT being stopped from the dashboard";
                urgent = true;
                detailRows = outsideRows(appName, "Crash, or someone stopped it directly on the server", timestamp);
            }
            // Required so the compiler knows the four values above are always assigned.
            default -> throw new IllegalArgumentException("Unknown lifecycle event type: " + eventType);
        }

        // A custom message replaces only the headline. The details table is always included, so the
        // custom text does not need to repeat those facts.
        String headlineHtml = customMessage != null
                ? RichEmailText.render(customMessage, appName, actorUsername, actorRole, timestamp)
                : EmailHtmlTemplate.escape(headline);

        String callToAction = urgent ? "Please investigate." : null;
        String html =
                EmailHtmlTemplate.renderWithHtmlHeadline(urgent, headlineHtml, detailRows, flapNote, callToAction);
        sendToAll(recipients, subject, html);
    }

    private static Function<Application, String> customMessageField(LifecycleEventType eventType) {
        return switch (eventType) {
            case STARTED_VIA_DASHBOARD -> Application::getEmailStartMessage;
            case STOPPED_VIA_DASHBOARD -> Application::getEmailStopMessage;
            case EXTERNAL_ONLINE -> Application::getEmailExternalOnlineMessage;
            case EXTERNAL_OFFLINE -> Application::getEmailExternalOfflineMessage;
        };
    }

    private static String dashboardRows(
            String appName, String verb, String actorUsername, String actorRole, String timestamp) {
        return EmailHtmlTemplate.row("Application", appName)
                + EmailHtmlTemplate.row("Action", verb + " via the Watchtower dashboard")
                + EmailHtmlTemplate.row("By", actorUsername + " (" + actorRole + ")")
                + EmailHtmlTemplate.row("Detected at", timestamp);
    }

    private static String outsideRows(String appName, String possibleCause, String timestamp) {
        return EmailHtmlTemplate.row("Application", appName)
                + EmailHtmlTemplate.row("Possible cause", possibleCause)
                + EmailHtmlTemplate.row("Detected at", timestamp);
    }

    /**
     * Sends an operational alert email to all SYS_ADMIN/ADMIN users,
     * not tied to any application's lifecycle event. Currently used
     * by {@code SmsNotificationService} to report Durbar send
     * failures, but deliberately generic (subject/body, no enum) so
     * it can be reused for other admin-facing alerts later.
     */
    @Async
    public void sendAdminAlert(String subject, String body) {
        Set<String> admins = recipientResolver.resolveAdminEmails();
        String html = EmailHtmlTemplate.render(true, subject, EmailHtmlTemplate.row("Details", body), null, null);
        sendToAll(admins, subject, html);
    }

    /** Sends one reset link to one address. The link holds the secret, so it is never logged. */
    @Async
    @Override
    public void sendPasswordReset(String to, String username, String link) {
        String subject = "Watchtower: reset your password";
        String html = EmailHtmlTemplate.render(
                false,
                "Reset your Watchtower password",
                EmailHtmlTemplate.row("User", username)
                        + EmailHtmlTemplate.row("Expires", "in 30 minutes")
                        // The template escapes its call-to-action, so the button is a row of its own.
                        + "<tr><td colspan=\"2\" style=\"padding:14px 0 0 0;\"><a href=\""
                        + EmailHtmlTemplate.escape(link)
                        + "\" style=\"background:#1565c0;color:#ffffff;padding:10px 18px;border-radius:4px;"
                        + "text-decoration:none;font-weight:bold;\">Choose a new password</a></td></tr>",
                null,
                null);
        sendToAll(Set.of(to), subject, html);
    }

    // One message per recipient, so one bad address does not stop the others.
    private void sendToAll(Set<String> recipients, String subject, String html) {
        for (String recipient : recipients) {
            try {
                MimeMessage mime = mailSender.createMimeMessage();
                MimeMessageHelper helper = new MimeMessageHelper(mime, false, "UTF-8");
                helper.setFrom(fromAddress);
                helper.setTo(recipient);
                helper.setSubject(subject);
                helper.setText(html, true); // true = isHtml
                mailSender.send(mime);
            } catch (MessagingException | RuntimeException e) {
                log.warn("Failed to send notification email to {}: {}", recipient, e.getMessage());
            }
        }
    }
}
