package com.bpl.orderapp.admin.notification;

import com.bpl.orderapp.admin.application.Application;
import com.bpl.orderapp.admin.application.ApplicationRepository;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the message an application has set to replace the standard wording of an email or SMS.
 *
 * <p>Every failure ends in {@code null}, meaning "use the standard wording": a missing custom message
 * must never stop an alert from being sent.
 */
final class CustomMessageLookup {

    private static final Logger log = LoggerFactory.getLogger(CustomMessageLookup.class);

    private final ApplicationRepository applicationRepository;

    CustomMessageLookup(ApplicationRepository applicationRepository) {
        this.applicationRepository = applicationRepository;
    }

    /**
     * @param eventType used only to say which message could not be read
     * @param field which of the application's messages to read, such as
     *     {@code Application::getSmsStartMessage}
     * @return the message, or {@code null} if it is missing or blank, the application does not exist, or
     *     reading it failed
     */
    String find(Long applicationId, LifecycleEventType eventType, Function<Application, String> field) {
        try {
            String message =
                    applicationRepository.findById(applicationId).map(field).orElse(null);
            return (message == null || message.isBlank()) ? null : message;
        } catch (Exception e) {
            log.warn(
                    "Failed to look up custom message for application id={} event={}: {}",
                    applicationId,
                    eventType,
                    e.getMessage());
            return null;
        }
    }
}
