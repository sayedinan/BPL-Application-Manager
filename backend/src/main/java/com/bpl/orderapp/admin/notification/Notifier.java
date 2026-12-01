package com.bpl.orderapp.admin.notification;

/**
 * A way of telling people that an application started, stopped, or changed outside the dashboard.
 *
 * <p>{@link EmailNotificationService} and {@code SmsNotificationService} implement it. Callers hold a
 * {@code List<Notifier>}, which Spring fills with whichever of them exist (possibly none), and call
 * each one. A new channel needs a new implementation and no change to the callers. Each implementation
 * finds its own recipients with {@link NotificationRecipientResolver}.
 */
public interface Notifier {

    /**
     * @param actorUsername null for EXTERNAL_ONLINE/EXTERNAL_OFFLINE (no logged-in actor exists)
     * @param actorRole null for the same two cases
     * @param flapNote optional extra sentence appended to the body (used when a
     *                 flapping application has just stabilized); null for the normal case
     */
    void notifyLifecycleEvent(
            Long applicationId,
            String appName,
            LifecycleEventType eventType,
            String actorUsername,
            String actorRole,
            String flapNote);
}
