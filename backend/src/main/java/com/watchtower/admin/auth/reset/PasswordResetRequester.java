package com.watchtower.admin.auth.reset;

import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.notification.EmailNotificationService;
import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Does all the work of a forgot-password request in the background, so the time the caller waits is the
 * same for every input. Neither the typed text, the token nor the link is logged or audited.
 */
@Component
public class PasswordResetRequester {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetRequester.class);

    private final PasswordResetService service;
    private final UserRepository users;
    private final AuditWriter auditWriter;
    private final ObjectProvider<EmailNotificationService> emailService;
    private final String publicUrl;

    public PasswordResetRequester(
            PasswordResetService service,
            UserRepository users,
            AuditWriter auditWriter,
            ObjectProvider<EmailNotificationService> emailService,
            @Value("${app.public-url:https://localhost:8443}") String publicUrl) {
        this.service = service;
        this.users = users;
        this.auditWriter = auditWriter;
        this.emailService = emailService;
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
    }

    /** @param sourceAddress read from the request by the caller, because the request is gone by now */
    @Async("passwordResetExecutor")
    public void request(String usernameOrEmail, String sourceAddress) {
        try {
            PasswordResetService.IssueResult issued = service.issue(usernameOrEmail);
            if (issued.isCooldown()) {
                // Real canonical user, but no token and nothing sent.
                User target = users.findByUsername(issued.cooldownUsername()).orElse(null);
                audit(
                        issued.cooldownUsername(),
                        target == null ? "UNKNOWN" : target.getRole(),
                        target == null ? null : target.getId(),
                        "FAILURE",
                        sourceAddress,
                        "failed PASSWORD_RESET_REQUEST (cooldown)",
                        Map.of("reason", "cooldown"));
                return;
            }
            if (issued.isEmpty()) {
                audit(
                        "(unknown user)",
                        "UNKNOWN",
                        null,
                        "FAILURE",
                        sourceAddress,
                        "failed PASSWORD_RESET_REQUEST (unknown user)");
                return;
            }
            PasswordResetService.IssuedReset reset = issued.orElseThrow();
            EmailNotificationService mail = emailService.getIfAvailable();
            if (mail == null) {
                log.warn("Password reset requested but email is not configured; no password reset email was sent");
            } else {
                mail.sendPasswordReset(
                        reset.email(), reset.username(), publicUrl + "/reset-password#token=" + reset.rawToken());
            }
            // The canonical name from the service, never the typed text.
            User target = users.findByUsername(reset.username()).orElse(null);
            audit(
                    reset.username(),
                    target == null ? "UNKNOWN" : target.getRole(),
                    target == null ? null : target.getId(),
                    "SUCCESS",
                    sourceAddress,
                    "PASSWORD_RESET_REQUEST (user='" + reset.username() + "')");
        } catch (RuntimeException e) {
            // Nobody is waiting for the answer; the message names no input.
            log.error("Password reset request failed", e);
        }
    }

    private void audit(
            String actor, String role, java.util.UUID targetUserId, String result, String sourceAddress, String what) {
        audit(actor, role, targetUserId, result, sourceAddress, what, Map.of());
    }

    private void audit(
            String actor,
            String role,
            java.util.UUID targetUserId,
            String result,
            String sourceAddress,
            String what,
            Map<String, Object> detail) {
        AuditWriter.bestEffort(
                what,
                () -> auditWriter.writeWithAddress(
                        "PASSWORD_RESET_REQUEST",
                        actor,
                        role,
                        null,
                        null,
                        targetUserId,
                        detail,
                        result,
                        sourceAddress));
    }
}
