package com.bpl.orderapp.admin.maintenance;

import static org.assertj.core.api.Assertions.assertThat;

import com.bpl.orderapp.admin.support.TestApp;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.jdbc.core.JdbcTemplate;

/** What the maintenance window API answers, as a browser sees it. */
class MaintenanceApiTest {

    @TempDir
    static Path dir;

    private static TestApp app;
    private static String admin;

    @BeforeAll
    static void start() throws Exception {
        app = new TestApp(dir);
        admin = app.login("admin");
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    private static String path(long applicationId) {
        return "/api/v1/applications/" + applicationId + "/maintenance";
    }

    private static Instant inTwoHours() {
        return Instant.now().plus(Duration.ofHours(2)).truncatedTo(ChronoUnit.SECONDS);
    }

    private static String body(Instant startsAt, Instant endsAt, String note) {
        return "{\"startsAt\":" + quoted(startsAt) + ",\"endsAt\":" + quoted(endsAt) + ",\"note\":"
                + (note == null ? "null" : "\"" + note + "\"") + "}";
    }

    private static String quoted(Instant instant) {
        return instant == null ? "null" : "\"" + instant + "\"";
    }

    private static List<String> auditDetails(long applicationId) {
        return app.ctx
                .getBean(JdbcTemplate.class)
                .queryForList(
                        "select detail from audit_logs where target_application_id = ?"
                                + " and action_type = 'UPDATE_APPLICATION' order by id",
                        String.class,
                        applicationId);
    }

    @Test
    void schedulingAnswersWithTheStoredWindowAndIsAudited() throws Exception {
        long id = app.createApplication("scheduled");
        Instant startsAt = inTwoHours();
        Instant endsAt = startsAt.plus(Duration.ofHours(1));

        HttpResponse<String> response = app.send("PUT", path(id), admin, body(startsAt, endsAt, "  patching  "));

        assertThat(response.statusCode()).isEqualTo(200);
        JSONAssert.assertEquals(
                "{\"startsAt\":\"" + startsAt + "\",\"endsAt\":\"" + endsAt + "\"}",
                response.body(),
                JSONCompareMode.STRICT);
        assertThat(auditDetails(id)).hasSize(1);
        JSONAssert.assertEquals(
                "{\"change\":\"maintenance_started\",\"startsAt\":\"" + startsAt + "\",\"endsAt\":\"" + endsAt
                        + "\",\"note\":\"patching\"}",
                auditDetails(id).get(0),
                JSONCompareMode.STRICT);
    }

    @Test
    void endingTwiceAnswersNoContentTwiceButIsAuditedOnce() throws Exception {
        long id = app.createApplication("ended");
        Instant startsAt = inTwoHours();
        app.send("PUT", path(id), admin, body(startsAt, startsAt.plus(Duration.ofHours(1)), null));

        assertThat(app.send("DELETE", path(id), admin, null).statusCode()).isEqualTo(204);
        assertThat(app.send("DELETE", path(id), admin, null).statusCode()).isEqualTo(204);

        assertThat(auditDetails(id)).hasSize(2);
        JSONAssert.assertEquals(
                "{\"change\":\"maintenance_ended\"}", auditDetails(id).get(1), JSONCompareMode.STRICT);
    }

    @Test
    void eachInvalidWindowIsRefusedWithItsOwnMessage() throws Exception {
        long id = app.createApplication("invalid");
        Instant start = inTwoHours();
        String duration = "The window must last between 5 minutes and 24 hours, and end after it starts";

        assertRefused(id, body(start, null, null), "endsAt is required");
        assertRefused(
                id, body(Instant.now().minus(Duration.ofMinutes(10)), start, null), "startsAt must not be in the past");
        Instant farAway = Instant.now().plus(Duration.ofDays(31));
        assertRefused(id, body(farAway, farAway.plus(Duration.ofHours(1)), null), "startsAt must be within 30 days");
        assertRefused(id, body(start, start.plus(Duration.ofMinutes(4)), null), duration);
        assertRefused(id, body(start, start.plus(Duration.ofMinutes(1441)), null), duration);
        Instant end = start.plus(Duration.ofHours(1));
        assertRefused(id, body(start, end, "x".repeat(201)), "note must be at most 200 characters");
        assertRefused(id, body(start, end, "two\\nlines"), "note must not contain control characters or line breaks");
        assertThat(auditDetails(id)).isEmpty();
    }

    private void assertRefused(long id, String json, String message) throws Exception {
        HttpResponse<String> response = app.send("PUT", path(id), admin, json);
        assertThat(response.statusCode()).as(message).isEqualTo(400);
        JSONAssert.assertEquals(
                "{\"code\":\"VALIDATION_FAILED\",\"detail\":\"" + message + "\"}",
                response.body(),
                JSONCompareMode.LENIENT);
    }

    @Test
    void aMissingApplicationIsReportedBeforeAnInvalidWindow() throws Exception {
        HttpResponse<String> response = app.send("PUT", path(999_999), admin, body(null, null, null));

        assertThat(response.statusCode()).isEqualTo(404);
    }

    @Test
    void aUserWithoutTheApplicationIsRefusedAndAnAssignedUserIsAllowed() throws Exception {
        long id = app.createApplication("assigned");
        UUID userId = app.createUser("maintainer", "USER", false);
        String user = app.login("maintainer");
        Instant startsAt = inTwoHours();
        String json = body(startsAt, startsAt.plus(Duration.ofHours(1)), null);

        assertThat(app.send("PUT", path(id), user, json).statusCode()).isEqualTo(403);
        app.assignApplication(userId, id);
        assertThat(app.send("PUT", path(id), user, json).statusCode()).isEqualTo(200);
    }
}
