package com.watchtower.admin.auth.reset;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.notification.EmailNotificationService;
import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** Called directly, so the work runs on the test thread ({@code @Async} only applies through Spring). */
class PasswordResetRequesterTest {

    PasswordResetService service = mock(PasswordResetService.class);
    UserRepository users = mock(UserRepository.class);
    AuditWriter audit = mock(AuditWriter.class);
    EmailNotificationService mail = mock(EmailNotificationService.class);

    @SuppressWarnings("unchecked")
    ObjectProvider<EmailNotificationService> provider = mock(ObjectProvider.class);

    PasswordResetRequester requester;

    @BeforeEach
    void setUp() {
        requester = new PasswordResetRequester(service, users, audit, provider, "https://app.example/");
    }

    private User user() {
        User u = new User();
        u.setUsername("inan");
        u.setRole("USER");
        return u;
    }

    @Test
    void knownUser_sendsFragmentLink_andAuditsWithoutToken() {
        when(provider.getIfAvailable()).thenReturn(mail);
        when(service.issue("INAN"))
                .thenReturn(new PasswordResetService.IssueResult(
                        new PasswordResetService.IssuedReset("inan", "i@example.com", "tok123"), null));
        when(users.findByUsername("inan")).thenReturn(Optional.of(user()));

        requester.request("INAN", "203.0.113.5");

        verify(mail).sendPasswordReset("i@example.com", "inan", "https://app.example/reset-password#token=tok123");
        verify(audit)
                .writeWithAddress(
                        eq("PASSWORD_RESET_REQUEST"),
                        eq("inan"),
                        eq("USER"),
                        any(),
                        any(),
                        any(),
                        argThat(d -> !d.toString().contains("tok123")),
                        eq("SUCCESS"),
                        eq("203.0.113.5"));
    }

    @Test
    void unknownUser_auditsUnknownUser_andSendsNothing() {
        when(service.issue("ghost")).thenReturn(new PasswordResetService.IssueResult(null, null));

        requester.request("ghost", "203.0.113.5");

        verify(mail, never()).sendPasswordReset(any(), any(), any());
        verify(audit)
                .writeWithAddress(
                        eq("PASSWORD_RESET_REQUEST"),
                        eq("(unknown user)"),
                        eq("UNKNOWN"),
                        any(),
                        any(),
                        any(),
                        any(),
                        eq("FAILURE"),
                        eq("203.0.113.5"));
    }

    @Test
    void cooldown_auditsRealUserWithCooldownDetail_andSendsNothing() {
        when(service.issue("inan")).thenReturn(new PasswordResetService.IssueResult(null, "inan"));
        when(users.findByUsername("inan")).thenReturn(Optional.of(user()));

        requester.request("inan", "203.0.113.5");

        verify(mail, never()).sendPasswordReset(any(), any(), any());
        verify(audit)
                .writeWithAddress(
                        eq("PASSWORD_RESET_REQUEST"),
                        eq("inan"),
                        eq("USER"),
                        any(),
                        any(),
                        any(),
                        eq(java.util.Map.of("reason", "cooldown")),
                        eq("FAILURE"),
                        eq("203.0.113.5"));
    }

    @Test
    void noMailBean_doesNotThrow() {
        when(provider.getIfAvailable()).thenReturn(null);
        when(service.issue("inan"))
                .thenReturn(new PasswordResetService.IssueResult(
                        new PasswordResetService.IssuedReset("inan", "i@example.com", "tok"), null));

        requester.request("inan", "203.0.113.5");

        verify(mail, never()).sendPasswordReset(any(), any(), any());
    }
}
