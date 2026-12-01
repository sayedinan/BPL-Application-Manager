package com.bpl.orderapp.admin.notification;

import com.bpl.orderapp.admin.application.Application;
import com.bpl.orderapp.admin.application.ApplicationRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;

/**
 * Sends lifecycle alerts by SMS through the Durbar gateway. It exists only when both the mail user name
 * and the SMS user id are set (see {@link NotificationConfig}). Like email, its public method is
 * {@code @Async}, so a slow gateway does not hold up the caller.
 *
 * <p>Each number gets its own request, so a failure can be traced to one number. Every attempt is
 * recorded in the {@code sms_send_log} table. A failed message is not retried; because it would
 * otherwise go unnoticed, admins are told by email.
 */
public class SmsNotificationService implements Notifier {

    private static final Logger log = LoggerFactory.getLogger(SmsNotificationService.class);

    private final DurbarSmsClient durbarSmsClient;
    private final SmsSendLogRepository smsSendLogRepository;
    private final NotificationRecipientResolver recipientResolver;
    private final Optional<EmailNotificationService> emailNotificationService;
    private final CustomMessageLookup customMessages;

    public SmsNotificationService(
            DurbarSmsClient durbarSmsClient,
            SmsSendLogRepository smsSendLogRepository,
            NotificationRecipientResolver recipientResolver,
            Optional<EmailNotificationService> emailNotificationService,
            ApplicationRepository applicationRepository) {
        this.durbarSmsClient = durbarSmsClient;
        this.smsSendLogRepository = smsSendLogRepository;
        this.recipientResolver = recipientResolver;
        this.emailNotificationService = emailNotificationService;
        this.customMessages = new CustomMessageLookup(applicationRepository);
    }

    @Async
    @Override
    public void notifyLifecycleEvent(
            Long applicationId,
            String appName,
            LifecycleEventType eventType,
            String actorUsername,
            String actorRole,
            String flapNote) {
        Set<String> recipients = recipientResolver.resolvePhoneNumbersForApplication(applicationId);
        if (recipients.isEmpty()) {
            return;
        }
        String smsText = buildMessage(applicationId, appName, eventType, actorUsername, actorRole, flapNote);
        for (String phoneNumber : recipients) {
            sendOne(applicationId, phoneNumber, eventType, smsText);
        }
    }

    private void sendOne(Long applicationId, String phoneNumber, LifecycleEventType eventType, String smsText) {
        DurbarSmsClient.SmsSendResult result;
        try {
            result = durbarSmsClient.send(phoneNumber, smsText);
        } catch (Exception e) {
            result = new DurbarSmsClient.SmsSendResult(true, null, "Unexpected error: " + e.getMessage());
        }

        logAttempt(applicationId, phoneNumber, eventType, result);

        if (result.isError()) {
            log.warn("SMS send failed for {}: {}", phoneNumber, result.message());
            escalate(phoneNumber, eventType, result);
        }
    }

    private void logAttempt(
            Long applicationId,
            String phoneNumber,
            LifecycleEventType eventType,
            DurbarSmsClient.SmsSendResult result) {
        try {
            smsSendLogRepository.save(new SmsSendLog(
                    applicationId,
                    phoneNumber,
                    eventType.name(),
                    result.isError(),
                    result.insertedSmsIds(),
                    result.message()));
        } catch (Exception e) {
            log.warn("Failed to write sms_send_log row for {}: {}", phoneNumber, e.getMessage());
        }
    }

    private void escalate(String phoneNumber, LifecycleEventType eventType, DurbarSmsClient.SmsSendResult result) {
        if (emailNotificationService.isEmpty()) {
            return; // no email module active either — nothing left to escalate through
        }
        String subject = "⚠️ Watchtower ALERT: SMS delivery failed";
        String body = "An SMS notification (" + eventType + ") to " + phoneNumber
                + " failed to send via Durbar. Reason: " + result.message()
                + ". Detected at " + NotificationTimeFormatter.format(Instant.now()) + ".";
        emailNotificationService.get().sendAdminAlert(subject, body);
    }

    private String buildMessage(
            Long applicationId,
            String appName,
            LifecycleEventType eventType,
            String actorUsername,
            String actorRole,
            String flapNote) {
        String customMessage = customMessages.find(applicationId, eventType, customMessageField(eventType));
        String message;
        if (customMessage != null) {
            message = NotificationMessageTemplates.substitute(
                    customMessage, appName, actorUsername, actorRole, NotificationTimeFormatter.format(Instant.now()));
        } else {
            message = standardText(appName, eventType, actorUsername, actorRole);
            if (flapNote != null) {
                message = message + " (Was flapping, now stabilized.)";
            }
        }
        // Custom and standard texts are both cut here. The database limit applies to a custom message
        // before {appName} and the other placeholders are filled in, so only this guarantees one SMS.
        return NotificationMessageTemplates.truncateForSms(message);
    }

    private static String standardText(
            String appName, LifecycleEventType eventType, String actorUsername, String actorRole) {
        return switch (eventType) {
            case STARTED_VIA_DASHBOARD ->
                "WT: " + appName + " started via dashboard by " + actorUsername + " (" + actorRole + ").";
            case STOPPED_VIA_DASHBOARD ->
                "WT: " + appName + " stopped via dashboard by " + actorUsername + " (" + actorRole + ").";
            case EXTERNAL_ONLINE -> "WT ALERT: " + appName + " came online OUTSIDE the dashboard. Please verify.";
            case EXTERNAL_OFFLINE ->
                "WT ALERT: " + appName + " went offline OUTSIDE the dashboard. Please investigate.";
        };
    }

    private static Function<Application, String> customMessageField(LifecycleEventType eventType) {
        return switch (eventType) {
            case STARTED_VIA_DASHBOARD -> Application::getSmsStartMessage;
            case STOPPED_VIA_DASHBOARD -> Application::getSmsStopMessage;
            case EXTERNAL_ONLINE -> Application::getSmsExternalOnlineMessage;
            case EXTERNAL_OFFLINE -> Application::getSmsExternalOfflineMessage;
        };
    }
}
