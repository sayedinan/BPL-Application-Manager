package com.watchtower.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.watchtower.admin.notification.EmailNotificationService;
import com.watchtower.admin.support.TestApp;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Forgot and reset password against the running app. */
@ExtendWith(OutputCaptureExtension.class)
class ForgotPasswordApiTest {

    private static final String FORGOT = "/api/v1/auth/forgot-password";
    private static final String RESET = "/api/v1/auth/reset-password";
    private static final String ME = "/api/v1/auth/me";
    private static final String FIXED = "If the account exists and has an email, we've sent a link. "
            + "Otherwise, ask an admin to reset your password.";
    private static final String NEW_PASSWORD = "Quite-New-Secret-7!x";

    @TempDir
    static Path dir;

    @TempDir
    static Path limitedDir;

    private static TestApp app;

    @BeforeAll
    static void start() {
        // The limit is per address and all tests share one, so it is lifted here and tested on its own app.
        app = new TestApp(dir, "--rate-limit.password-reset-per-minute=1000");
    }

    @AfterAll
    static void stop() throws Exception {
        drainBackgroundWork(app);
        app.close();
    }

    /** Forgot-password work runs in the background; it must be finished before the database file is closed. */
    private static void drainBackgroundWork(TestApp target) throws Exception {
        var executor = target.ctx.getBean("passwordResetExecutor", ThreadPoolTaskExecutor.class);
        executor.shutdown();
        assertThat(executor.getThreadPoolExecutor().awaitTermination(10, TimeUnit.SECONDS))
                .isTrue();
    }

    private static String forgot(String who) {
        return "{\"usernameOrEmail\":\"" + who + "\"}";
    }

    private static String reset(String token, String password) {
        return "{\"token\":\"" + token + "\",\"newPassword\":\"" + password + "\"}";
    }

    /**
     * Registers a mock mail service while {@code body} runs and waits for {@code expected} emails: the
     * request is handled in the background, so the mail arrives after the answer.
     */
    private static List<String[]> withMailBean(int expected, ThrowingRunnable body) throws Exception {
        EmailNotificationService mail = mock(EmailNotificationService.class);
        DefaultListableBeanFactory factory = (DefaultListableBeanFactory) app.ctx.getBeanFactory();
        factory.registerSingleton("emailNotificationService", mail);
        ArgumentCaptor<String> to = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
        try {
            body.run();
            verify(mail, org.mockito.Mockito.timeout(5000).times(expected))
                    .sendPasswordReset(to.capture(), user.capture(), link.capture());
        } finally {
            factory.destroySingleton("emailNotificationService");
        }
        List<String[]> sent = new ArrayList<>();
        for (int i = 0; i < to.getAllValues().size(); i++) {
            sent.add(new String[] {
                to.getAllValues().get(i),
                user.getAllValues().get(i),
                link.getAllValues().get(i)
            });
        }
        return sent;
    }

    private static void awaitTrue(java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) Thread.sleep(50);
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static String tokenOf(String link) {
        return link.substring(link.indexOf("#token=") + "#token=".length());
    }

    /** The stored source address of every entry of this action. */
    private static List<String> sourceAddresses(String action) {
        return app.ctx
                .getBean(JdbcTemplate.class)
                .query("select source_ip from audit_logs where action_type = ?", (rs, n) -> rs.getString(1), action);
    }

    private static List<String> audit(String action) {
        return app.ctx
                .getBean(JdbcTemplate.class)
                .query(
                        "select actor_username, actor_role, result, detail from audit_logs where action_type = ?"
                                + " order by id",
                        (rs, n) ->
                                rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|" + rs.getString(4),
                        action);
    }

    @Test
    void forgot_unknownAndKnown_sameBodyAndStatus() throws Exception {
        app.createUser("known1", "USER", false);

        HttpResponse<String> known = app.send("POST", FORGOT, null, forgot("known1"));
        HttpResponse<String> unknown = app.send("POST", FORGOT, null, forgot("nobody-at-all"));

        assertThat(known.statusCode()).isEqualTo(200);
        assertThat(unknown.statusCode()).isEqualTo(200);
        assertThat(known.body()).isEqualTo(unknown.body());
        assertThat(known.body()).contains(FIXED);
    }

    @Test
    void forgot_knownUser_sendsEmailWithFragmentLink() throws Exception {
        app.createUser("mailed", "USER", false);

        List<String[]> sent = withMailBean(1, () -> app.send("POST", FORGOT, null, forgot("MAILED")));

        assertThat(sent).hasSize(1);
        assertThat(sent.get(0)[0]).isEqualTo("mailed@example.com");
        // The canonical name, not the typed "MAILED".
        assertThat(sent.get(0)[1]).isEqualTo("mailed");
        String publicUrl = app.ctx.getEnvironment().getProperty("app.public-url");
        assertThat(sent.get(0)[2]).startsWith(publicUrl + "/reset-password#token=");
    }

    @Test
    void forgot_noMailBean_stillOk(CapturedOutput output) throws Exception {
        app.createUser("nomail", "USER", false);

        HttpResponse<String> response = app.send("POST", FORGOT, null, forgot("nomail"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains(FIXED);
        awaitTrue(() -> output.getAll().contains("password reset email"));
        assertThat(output.getAll()).contains("WARN").contains("password reset email");
    }

    @Test
    void forgot_audited_withoutToken(CapturedOutput output) throws Exception {
        app.createUser("audited2", "USER", false);

        List<String[]> sent = withMailBean(1, () -> {
            app.send("POST", FORGOT, null, forgot("Audited2"));
            long unknownBefore = audit("PASSWORD_RESET_REQUEST").stream()
                    .filter(e -> e.startsWith("(unknown user)"))
                    .count();
            app.send("POST", FORGOT, null, forgot("typed-name-nobody"));
            awaitTrue(() -> audit("PASSWORD_RESET_REQUEST").contains("audited2|USER|SUCCESS|{}")
                    && audit("PASSWORD_RESET_REQUEST").stream()
                                    .filter(e -> e.startsWith("(unknown user)"))
                                    .count()
                            > unknownBefore);
        });
        String token = tokenOf(sent.get(0)[2]);

        assertThat(audit("PASSWORD_RESET_REQUEST"))
                .contains("audited2|USER|SUCCESS|{}", "(unknown user)|UNKNOWN|FAILURE|{}");
        // Known and unknown account alike carry the caller's address (the test client is on this machine).
        assertThat(sourceAddresses("PASSWORD_RESET_REQUEST"))
                .isNotEmpty()
                .allMatch(ip -> ip != null
                        && java.util.Set.of("127.0.0.1", "0:0:0:0:0:0:0:1", "::1")
                                .contains(ip));
        assertThat(audit("PASSWORD_RESET_REQUEST")).noneMatch(e -> e.contains(token) || e.contains("typed-name"));
        assertThat(output.getAll()).doesNotContain(token);
    }

    @Test
    void forgot_withinCooldown_auditsRealUserWithCooldownDetail_andSameResponse() throws Exception {
        app.createUser("coolaudit", "USER", false);

        List<String[]> sent = withMailBean(1, () -> {
            app.send("POST", FORGOT, null, forgot("coolaudit"));
        });
        HttpResponse<String> second = app.send("POST", FORGOT, null, forgot("coolaudit"));

        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(second.body()).contains(FIXED);
        awaitTrue(() -> audit("PASSWORD_RESET_REQUEST").contains("coolaudit|USER|FAILURE|{\"reason\":\"cooldown\"}"));
        assertThat(audit("PASSWORD_RESET_REQUEST")).contains("coolaudit|USER|FAILURE|{\"reason\":\"cooldown\"}");
        assertThat(audit("PASSWORD_RESET_REQUEST")).noneMatch(e -> e.contains(tokenOf(sent.get(0)[2])));
    }

    @Test
    void reset_valid_204_andOldSessionRevoked() throws Exception {
        app.createUser("resetme", "USER", false);
        String cookie = app.login("resetme");
        assertThat(app.send("GET", ME, cookie, null).statusCode()).isEqualTo(200);

        List<String[]> sent = withMailBean(1, () -> app.send("POST", FORGOT, null, forgot("resetme")));
        String token = tokenOf(sent.get(0)[2]);

        HttpResponse<String> response = app.send("POST", RESET, null, reset(token, NEW_PASSWORD));

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(app.send("GET", ME, cookie, null).statusCode()).isEqualTo(401);
        HttpResponse<String> login = app.send(
                "POST", "/api/v1/auth/login", null, "{\"username\":\"resetme\",\"password\":\"" + NEW_PASSWORD + "\"}");
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(audit("PASSWORD_RESET")).contains("resetme|USER|SUCCESS|{}");
        // The same link cannot be used again.
        assertThat(app.send("POST", RESET, null, reset(token, NEW_PASSWORD + "2"))
                        .statusCode())
                .isEqualTo(400);
    }

    @Test
    void reset_badToken_400() throws Exception {
        HttpResponse<String> bad = app.send("POST", RESET, null, reset("not-a-real-token", NEW_PASSWORD));

        assertThat(bad.statusCode()).isEqualTo(400);
        assertThat(bad.body()).contains("This link is invalid or has expired. Request a new one.");
        assertThat(audit("PASSWORD_RESET")).contains("(unknown user)|UNKNOWN|FAILURE|{}");
        assertThat(audit("PASSWORD_RESET")).noneMatch(e -> e.contains("not-a-real-token"));

        // A weak password is also a 400, and the link stays usable.
        app.createUser("weakone", "USER", false);
        List<String[]> sent = withMailBean(1, () -> app.send("POST", FORGOT, null, forgot("weakone")));
        String token = tokenOf(sent.get(0)[2]);
        HttpResponse<String> weak = app.send("POST", RESET, null, reset(token, "Xx-weakone-9!"));
        assertThat(weak.statusCode()).isEqualTo(400);
        assertThat(weak.body()).contains("New password");
        assertThat(app.send("POST", RESET, null, reset(token, NEW_PASSWORD)).statusCode())
                .isEqualTo(204);
    }

    @Test
    void reset_passwordRulesOfChangePasswordApply_andTokenSurvives() throws Exception {
        app.createUser("rulesuser", "USER", false);
        List<String[]> sent = withMailBean(1, () -> app.send("POST", FORGOT, null, forgot("rulesuser")));
        String token = tokenOf(sent.get(0)[2]);

        assertThat(app.send("POST", RESET, null, reset(token, "short")).statusCode())
                .isEqualTo(400);
        assertThat(app.send("POST", RESET, null, reset(token, "alllowercase1")).statusCode())
                .isEqualTo(400);
        assertThat(app.send("POST", RESET, null, reset(token, NEW_PASSWORD)).statusCode())
                .isEqualTo(204);
    }

    @Test
    void forgot_overRateLimit_429() throws Exception {
        try (TestApp limited = new TestApp(limitedDir, "--rate-limit.password-reset-per-minute=2")) {
            List<Integer> statuses = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                statuses.add(limited.send("POST", FORGOT, null, forgot("u" + i)).statusCode());
            }
            assertThat(statuses).contains(429);
            // The reset address shares the same per-address limit.
            assertThat(limited.send("POST", RESET, null, reset("x", NEW_PASSWORD))
                            .statusCode())
                    .isEqualTo(429);
            drainBackgroundWork(limited);
        }
    }

    @Test
    void endpoints_reachableWithoutLogin() throws Exception {
        assertThat(app.send("POST", FORGOT, null, forgot("anyone")).statusCode())
                .isEqualTo(200);
        assertThat(app.send("POST", RESET, null, reset("nope", NEW_PASSWORD)).statusCode())
                .isEqualTo(400);
        // Like sign-in, they still need the CSRF header.
        assertThat(app.sendWithoutCsrfHeader("POST", FORGOT, null).statusCode()).isEqualTo(403);
        assertThat(app.sendWithoutCsrfHeader("POST", RESET, null).statusCode()).isEqualTo(403);
    }

    @Test
    void reset_byUserWhoMustChangePassword_isNotBlocked() throws Exception {
        app.createUser("mustchange", "USER", true);
        String cookie = app.login("mustchange");
        List<String[]> sent = withMailBean(1, () -> app.send("POST", FORGOT, cookie, forgot("mustchange")));
        String token = tokenOf(sent.get(0)[2]);

        HttpResponse<String> response = app.send("POST", RESET, cookie, reset(token, NEW_PASSWORD));

        assertThat(response.statusCode()).isEqualTo(204);
    }
}
