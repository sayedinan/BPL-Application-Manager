package com.watchtower.admin.auth.reset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.watchtower.admin.application.ApplicationRepository;
import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.notification.EmailNotificationService;
import com.watchtower.admin.notification.NotificationRecipientResolver;
import com.watchtower.admin.notification.PasswordResetMailer;
import com.watchtower.admin.user.UserRepository;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * The other reset tests replace the mail service with a mock, which hid this: with {@code @EnableAsync} the
 * real {@link EmailNotificationService} becomes an interface proxy, so looking it up by its class finds
 * nothing and no reset email is sent. This builds the real service behind the real async proxy.
 */
class PasswordResetMailerWiringTest {

    static final List<MimeMessage> SENT = new ArrayList<>();

    @Configuration
    @EnableAsync
    static class Wiring {

        @Bean
        SyncTaskExecutor taskExecutor() {
            return new SyncTaskExecutor();
        }

        @Bean
        SyncTaskExecutor passwordResetExecutor() {
            return new SyncTaskExecutor();
        }

        @Bean
        EmailNotificationService emailNotificationService() {
            JavaMailSender sender = mock(JavaMailSender.class);
            when(sender.createMimeMessage()).thenAnswer(i -> new MimeMessage(Session.getInstance(new Properties())));
            doAnswer(i -> SENT.add(i.getArgument(0))).when(sender).send(any(MimeMessage.class));
            return new EmailNotificationService(
                    sender,
                    "watchtower@example.test",
                    mock(NotificationRecipientResolver.class),
                    mock(ApplicationRepository.class));
        }

        @Bean
        PasswordResetService passwordResetService() {
            PasswordResetService service = mock(PasswordResetService.class);
            when(service.issue("miraj"))
                    .thenReturn(new PasswordResetService.IssueResult(
                            new PasswordResetService.IssuedReset("miraj", "miraj@example.test", "tok"), null));
            return service;
        }

        @Bean
        PasswordResetRequester passwordResetRequester(
                PasswordResetService service,
                org.springframework.beans.factory.ObjectProvider<PasswordResetMailer> mailer) {
            UserRepository users = mock(UserRepository.class);
            when(users.findByUsername(any())).thenReturn(Optional.empty());
            return new PasswordResetRequester(
                    service, users, mock(AuditWriter.class), mailer, "https://staging.example.test:8443/");
        }
    }

    @Test
    void realEmailServiceBehindAsyncProxyReceivesTheResetMail() throws Exception {
        SENT.clear();
        try (var ctx = new AnnotationConfigApplicationContext(Wiring.class)) {
            ctx.getBean(PasswordResetRequester.class).request("miraj", "203.0.113.7");
        }
        assertEquals(1, SENT.size(), "one reset email must reach the mail sender");
        assertEquals("miraj@example.test", SENT.get(0).getAllRecipients()[0].toString());
    }
}
