package com.watchtower.admin.notification;

/**
 * Sends a password reset link. An interface of its own because {@code @EnableAsync} wraps
 * {@link EmailNotificationService} in an interface proxy: the bean can be found by its interfaces,
 * never by its class.
 */
public interface PasswordResetMailer {

    /** The link holds the secret, so implementations never log it. */
    void sendPasswordReset(String to, String username, String link);
}
