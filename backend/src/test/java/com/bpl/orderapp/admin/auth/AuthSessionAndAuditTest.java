package com.bpl.orderapp.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.bpl.orderapp.admin.support.TestApp;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/** Sign-in, sign-out and password change against the running app: sessions and audit entries. */
@ExtendWith(OutputCaptureExtension.class)
class AuthSessionAndAuditTest {

    private static final String LOGIN = "/api/v1/auth/login";
    private static final String CHANGE = "/api/v1/auth/change-password";
    private static final String LOGOUT = "/api/v1/auth/logout";
    private static final String ME = "/api/v1/auth/me";
    private static final String NEW_PASSWORD = "Quite-New-Secret-7!x";

    @TempDir
    static Path dir;

    private static TestApp app;

    @BeforeAll
    static void start() throws Exception {
        app = new TestApp(dir);
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    private static String credentials(String username, String password) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
    }

    private static String change(String oldPassword, String newPassword) {
        return "{\"username\":\"ignored\",\"oldPassword\":\"" + oldPassword + "\",\"newPassword\":\"" + newPassword
                + "\"}";
    }

    private static int me(String cookie) throws Exception {
        return app.send("GET", ME, cookie, null).statusCode();
    }

    /** Each entry as "action|actor|role|has a target user|result|detail". */
    private static List<String> audit(String actor) {
        return app.ctx
                .getBean(JdbcTemplate.class)
                .query(
                        "select action_type, actor_username, actor_role, target_user_id, result, detail"
                                + " from audit_logs where actor_username = ? order by id",
                        (rs, n) -> rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|"
                                + (rs.getString(4) != null) + "|" + rs.getString(5) + "|" + rs.getString(6),
                        actor);
    }

    @Test
    void signingInAndOutIsAudited() throws Exception {
        app.createUser("audited", "USER", false);

        app.send("POST", LOGIN, null, credentials("audited", "wrong"));
        String cookie = app.login("audited");
        app.send("POST", LOGOUT, cookie, null);

        assertThat(audit("audited"))
                .containsExactly(
                        "LOGIN|audited|USER|true|FAILURE|{}",
                        "LOGIN|audited|USER|true|SUCCESS|{}",
                        "LOGOUT|audited|USER|false|SUCCESS|{}");
    }

    /** A session id works like a password while the session lives, so logs must not hold one. */
    @Test
    void signingOutDoesNotWriteTheSessionIdToTheLog(CapturedOutput output) throws Exception {
        app.createUser("quiet", "USER", false);
        String cookie = app.login("quiet");
        // The cookie holds the session id, encoded in Base64.
        String sessionId = new String(java.util.Base64.getDecoder().decode(cookie.substring("SESSION=".length())));

        app.send("POST", LOGOUT, cookie, null);

        assertThat(output.getAll()).contains("Logout");
        assertThat(output.getAll()).doesNotContain(sessionId);
    }

    @Test
    void anUnknownNameIsAuditedWithoutTheName() throws Exception {
        app.send("POST", LOGIN, null, credentials("nobody-here", "wrong"));

        assertThat(audit("(unknown user)")).contains("LOGIN|(unknown user)|UNKNOWN|false|FAILURE|{}");
        assertThat(audit("nobody-here")).isEmpty();
    }

    /** Checks the result only: both Spring Session and the controller clear the cookie. */
    @Test
    void signingOutEndsTheSessionAndClearsTheCookie() throws Exception {
        app.createUser("leaver", "USER", false);
        String cookie = app.login("leaver");

        HttpResponse<String> response = app.send("POST", LOGOUT, cookie, null);

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.headers().allValues("Set-Cookie"))
                .anyMatch(value -> value.startsWith("SESSION=;") && value.contains("Max-Age=0"));
        assertThat(me(cookie)).isEqualTo(401);
    }

    @Test
    void signingInAgainReplacesTheOldSession() throws Exception {
        app.createUser("again", "USER", false);
        String first = app.login("again");

        HttpResponse<String> response = app.send("POST", LOGIN, first, credentials("again", TestApp.PASSWORD));
        String second =
                response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];

        assertThat(second).isNotEqualTo(first);
        assertThat(me(first)).isEqualTo(401);
        assertThat(me(second)).isEqualTo(200);
    }

    @Test
    void changingThePasswordKeepsOnlyTheCurrentSession() throws Exception {
        app.createUser("rotator", "USER", true);
        String other = app.login("rotator");
        String current = app.login("rotator");

        HttpResponse<String> response = app.send("POST", CHANGE, current, change(TestApp.PASSWORD, NEW_PASSWORD));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).contains("\"username\":\"rotator\"").contains("\"mustChangePassword\":false");
        assertThat(me(current)).isEqualTo(200);
        assertThat(me(other)).isEqualTo(401);
        assertThat(audit("rotator")).last().isEqualTo("CHANGE_PASSWORD|rotator|USER|true|SUCCESS|{}");
    }

    @Test
    void refusedPasswordChangesSayWhyInThisOrder() throws Exception {
        app.createUser("careless", "USER", false);
        String cookie = app.login("careless");

        HttpResponse<String> wrong = app.send("POST", CHANGE, cookie, change("Wrong-Pass-1!", "Wrong-Pass-1!"));
        HttpResponse<String> same = app.send("POST", CHANGE, cookie, change(TestApp.PASSWORD, TestApp.PASSWORD));
        HttpResponse<String> named = app.send("POST", CHANGE, cookie, change(TestApp.PASSWORD, "Xx-careless-9!"));
        HttpResponse<String> common = app.send("POST", CHANGE, cookie, change(TestApp.PASSWORD, "Welcome-Back-99!"));

        // The current password is checked before anything about the new one.
        assertThat(wrong.statusCode()).isEqualTo(401);
        assertThat(same.statusCode()).isEqualTo(400);
        assertThat(same.body()).contains("New password must differ from the current password");
        assertThat(named.body()).contains("New password must not contain your username");
        assertThat(common.body()).contains("New password must not start with a common word");
        assertThat(audit("careless"))
                .filteredOn(entry -> entry.startsWith("CHANGE_PASSWORD"))
                .containsExactly("CHANGE_PASSWORD|careless|USER|true|FAILURE|{}");
        assertThat(me(cookie)).isEqualTo(200);
    }

    @Test
    void signingOutWithoutASessionWritesNothing() throws Exception {
        int before = count();

        HttpResponse<String> response = app.send("POST", LOGOUT, null, null);

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(count()).isEqualTo(before);
    }

    private static int count() {
        return app.ctx
                .getBean(JdbcTemplate.class)
                .queryForObject("select count(*) from audit_logs where action_type = 'LOGOUT'", Integer.class);
    }
}
