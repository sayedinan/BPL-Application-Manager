package com.bpl.orderapp.admin.health;

import static org.assertj.core.api.Assertions.assertThat;

import com.bpl.orderapp.admin.support.TestApp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What the health endpoints answer and record, as a browser sees it. Each test uses its own application.
 * The only server contacted is a small one on this computer.
 */
class HealthEndpointsTest {

    /** Nothing listens on port 1, so a saved configuration fails at once. */
    private static final String UNUSED = "http://127.0.0.1:1/health";

    private static final String SNAPSHOT =
            "{\"schemaVersion\":\"1.0\",\"status\":\"UP\",\"timestamp\":\"2026-01-01T00:00:00Z\",\"app\":{\"name\":\"sample\"}}";

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    static Path dir;

    private static TestApp app;
    private static String admin;
    private static HttpServer target;
    private static String targetUrl;

    @BeforeAll
    static void start() throws Exception {
        app = new TestApp(dir);
        admin = app.login("admin");
        target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        respond("/health", 200, SNAPSHOT);
        respond("/broken", 500, "no");
        target.start();
        targetUrl = "http://127.0.0.1:" + target.getAddress().getPort();
    }

    private static void respond(String path, int status, String body) {
        target.createContext(path, exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            } catch (IOException ignored) {
                // the client went away
            }
        });
    }

    @AfterAll
    static void stop() {
        target.stop(0);
        app.close();
    }

    private static String path(long id, String rest) {
        return "/api/v1/applications/" + id + "/health" + rest;
    }

    private static JsonNode get(long id, String rest) throws Exception {
        HttpResponse<String> response = app.send("GET", path(id, rest), admin, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static void assertJson(String expected, JsonNode actual) throws Exception {
        JSONAssert.assertEquals(expected, actual.toString(), JSONCompareMode.STRICT);
    }

    private static List<String> keys(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static HttpResponse<String> save(long id, String body) throws Exception {
        return app.send("PUT", path(id, "/config"), admin, body);
    }

    private static List<String> auditDetails(long id) {
        return app.ctx
                .getBean(JdbcTemplate.class)
                .queryForList(
                        "select detail from audit_logs where target_application_id = ?"
                                + " and action_type = 'UPDATE_APPLICATION' order by id",
                        String.class,
                        id);
    }

    private static void assertRefused(
            java.util.concurrent.Callable<HttpResponse<String>> request, int status, String message, String sent) {
        try {
            HttpResponse<String> response = request.call();
            assertThat(response.statusCode()).as(sent).isEqualTo(status);
            assertThat(response.body()).as(sent).contains(message);
        } catch (Exception e) {
            throw new AssertionError(sent, e);
        }
    }

    private static void check(long id, Instant at, boolean ok, Integer ms, Double cpu) {
        app.ctx
                .getBean(ApplicationHealthHistoryRepository.class)
                .save(new ApplicationHealthHistory(id, at, ok, ms, ok ? "UP" : null, cpu, null, null));
    }

    @Test
    void anUnmonitoredApplicationSaysOnlyThat() throws Exception {
        long id = app.createApplication("unmonitored");

        assertJson("{\"monitored\":false}", get(id, ""));
        assertJson("{\"configured\":false}", get(id, "/config"));
    }

    @Test
    void aConfiguredApplicationWithoutAReadingHasANullCheckedAt() throws Exception {
        long id = app.createApplication("not-checked-yet");
        ApplicationHealthConfig config = new ApplicationHealthConfig(id);
        // Disabled, so that no health check runs during the test.
        config.apply(false, UNUSED, null, 30);
        app.ctx.getBean(ApplicationHealthConfigRepository.class).save(config);

        assertJson("{\"monitored\":false,\"pollIntervalSeconds\":30,\"checkedAt\":null}", get(id, ""));
    }

    @Test
    void theLatestReadingKeepsEmptyValuesAsNull() throws Exception {
        long id = app.createApplication("one-reading");
        ApplicationHealthConfig config = new ApplicationHealthConfig(id);
        config.apply(false, UNUSED, null, 30);
        app.ctx.getBean(ApplicationHealthConfigRepository.class).save(config);
        ApplicationHealthLatest latest = new ApplicationHealthLatest(id);
        latest.record(Instant.parse("2026-01-02T03:04:05Z"), false, null, null, null, null, "Timed out", null, 2);
        app.ctx.getBean(ApplicationHealthLatestRepository.class).save(latest);

        JsonNode body = get(id, "");

        assertJson(
                "{\"monitored\":false,\"pollIntervalSeconds\":30,\"checkedAt\":\"2026-01-02T03:04:05Z\","
                        + "\"reachable\":false,\"httpStatus\":null,\"responseMs\":null,\"status\":null,"
                        + "\"error\":\"Timed out\",\"consecutiveFailures\":2,\"sslNotAfter\":null,"
                        + "\"sslDaysRemaining\":null,\"snapshot\":null}",
                body);
        assertThat(keys(body))
                .containsExactly(
                        "monitored",
                        "pollIntervalSeconds",
                        "checkedAt",
                        "reachable",
                        "httpStatus",
                        "responseMs",
                        "status",
                        "error",
                        "consecutiveFailures",
                        "sslNotAfter",
                        "sslDaysRemaining",
                        "snapshot");
    }

    @Test
    void historyAveragesTheChecksOfOneBucket() throws Exception {
        long id = app.createApplication("history");
        // The start of an earlier minute, so both checks fall into one bucket.
        Instant bucket = Instant.now().minusSeconds(600).truncatedTo(ChronoUnit.MINUTES);
        check(id, bucket.plusSeconds(1), true, 100, 10.04);
        check(id, bucket.plusSeconds(2), false, null, 20.04);
        check(id, bucket.plusSeconds(3), true, 101, null);

        JsonNode body = get(id, "/history?hours=1");

        assertJson(
                "{\"hours\":1,\"bucketSeconds\":60,\"checks\":3,\"failedChecks\":1,\"availabilityPercent\":66.7,"
                        + "\"points\":[{\"t\":\"" + bucket + "\",\"checks\":3,\"failedChecks\":1,"
                        + "\"avgResponseMs\":101,\"avgCpuPercent\":15.0,\"avgMemoryPercent\":null,"
                        + "\"avgDiskPercent\":null}]}",
                body);
        assertThat(keys(body))
                .containsExactly("hours", "bucketSeconds", "checks", "failedChecks", "availabilityPercent", "points");
    }

    @Test
    void emptyHistoryHasANullAvailability() throws Exception {
        long id = app.createApplication("no-history");

        assertJson(
                "{\"hours\":24,\"bucketSeconds\":360,\"checks\":0,\"failedChecks\":0,"
                        + "\"availabilityPercent\":null,\"points\":[]}",
                get(id, "/history"));
        assertThat(get(id, "/history?hours=720").get("bucketSeconds").asInt()).isEqualTo(10800);
    }

    @Test
    void historyAndUptimeRefuseUnknownRanges() throws Exception {
        long id = app.createApplication("bad-ranges");

        Map.of(
                        "/history?hours=0", "hours must be between 1 and 720",
                        "/history?hours=721", "hours must be between 1 and 720",
                        "/uptime?range=year", "range must be day, week or month")
                .forEach((rest, message) ->
                        assertRefused(() -> app.send("GET", path(id, rest), admin, null), 400, message, rest));
    }

    @Test
    void uptimeHasOneBarForEachPeriod() throws Exception {
        long id = app.createApplication("uptime");
        Instant now = Instant.now();
        check(id, now, true, 5, null);
        check(id, now, false, null, null);

        JsonNode day = get(id, "/uptime?tz=UTC");
        JsonNode week = get(id, "/uptime?range=week&tz=UTC");
        JsonNode month = get(id, "/uptime?range=month&tz=UTC");

        assertThat(keys(day))
                .containsExactly("range", "timeZone", "checks", "failedChecks", "availabilityPercent", "bars");
        assertThat(day.get("timeZone").asText()).isEqualTo("UTC");
        assertThat(day.get("availabilityPercent").asDouble()).isEqualTo(50.0);
        assertThat(day.get("bars")).hasSize(24);
        assertThat(week.get("bars")).hasSize(7);
        assertThat(month.get("bars")).hasSize(30);
        JsonNode today = week.get("bars").get(6);
        assertThat(keys(today)).containsExactly("start", "end", "checks", "failedChecks", "future", "slices");
        assertThat(today.get("start").asText())
                .isEqualTo(now.truncatedTo(ChronoUnit.DAYS).toString());
        assertThat(today.get("checks").asLong()).isEqualTo(2);
        assertThat(today.get("failedChecks").asLong()).isEqualTo(1);
        assertThat(today.get("future").asBoolean()).isFalse();
        assertThat(today.get("slices")).hasSize(24);
        int hour = now.atZone(java.time.ZoneOffset.UTC).getHour();
        assertThat(today.get("slices").get(hour).toString()).isEqualTo("[2,1]");
        assertThat(day.get("bars").get(hour).get("slices")).hasSize(12);
    }

    @Test
    void anUnknownTimeZoneFallsBackToTheServerZone() throws Exception {
        long id = app.createApplication("odd-zone");

        assertThat(get(id, "/uptime?tz=Nowhere/City").get("timeZone").asText())
                .isEqualTo(java.time.ZoneId.systemDefault().getId());
    }

    @Test
    void savingHidesTheKeyAndAuditsWithoutKeyOrAddress() throws Exception {
        long id = app.createApplication("saved");

        HttpResponse<String> response = save(id, "{\"url\":\" " + UNUSED + " \",\"apiKey\":\" very-secret \"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEmpty();
        JsonNode config = get(id, "/config");
        assertJson(
                "{\"configured\":true,\"enabled\":true,\"url\":\"" + UNUSED + "\",\"hasApiKey\":true,"
                        + "\"tlsPinSha256\":null,\"pollIntervalSeconds\":10}",
                config);
        assertThat(keys(config))
                .containsExactly("configured", "enabled", "url", "hasApiKey", "tlsPinSha256", "pollIntervalSeconds");
        assertThat(auditDetails(id)).hasSize(1);
        assertJson(
                "{\"change\":\"health_config\",\"enabled\":true,\"tls\":\"none\",\"apiKey\":\"set\","
                        + "\"pollIntervalSeconds\":10}",
                JSON.readTree(auditDetails(id).get(0)));
    }

    @Test
    void theSavedKeyIsNotSentToAnotherAddress() throws Exception {
        long id = app.createApplication("moved");
        save(id, "{\"url\":\"" + UNUSED + "\",\"apiKey\":\"k\"}");
        String elsewhere = "{\"url\":\"http://127.0.0.1:2/health\"}";

        HttpResponse<String> saved = save(id, elsewhere);
        HttpResponse<String> tested = app.send("POST", path(id, "/test"), admin, elsewhere);

        assertThat(saved.statusCode()).isEqualTo(400);
        assertThat(tested.statusCode()).isEqualTo(400);
        assertThat(save(id, "{\"url\":\"" + UNUSED + "/other\"}").statusCode()).isEqualTo(200);
        assertThat(save(id, "{\"url\":\"http://127.0.0.1:2/health\",\"apiKey\":\"\"}")
                        .statusCode())
                .isEqualTo(200);
        assertThat(get(id, "/config").get("hasApiKey").asBoolean()).isFalse();
        assertThat(auditDetails(id).getLast()).contains("\"apiKey\":\"removed\"");
    }

    @Test
    void badSettingsAreRefusedAndNothingIsSaved() throws Exception {
        long id = app.createApplication("bad-settings");
        String ok = "\"url\":\"" + UNUSED + "\"";
        String secure = "\"url\":\"https://127.0.0.1:1/health\"";
        String noUrl = "url is required (at most 2048 characters)";
        String interval = "pollIntervalSeconds must be between 3 and 300";
        String badScheme = "url must start with http:// or https:// and include a host";

        List<List<String>> cases = List.of(
                List.of("{}", noUrl),
                List.of("{\"url\":\"ftp://host/x\"}", badScheme),
                List.of(
                        "{\"url\":\"http://user:pass@host/x\"}",
                        "url must not contain a user name or password; use the API key field"),
                List.of("{\"url\":\"http://host:70000/x\"}", "url has an invalid port (use 1 to 65535)"),
                List.of("{\"url\":\"http://" + "a".repeat(2050) + "\"}", noUrl),
                List.of("{" + ok + ",\"pollIntervalSeconds\":2}", interval),
                List.of("{" + ok + ",\"pollIntervalSeconds\":301}", interval),
                List.of(
                        "{" + secure + ",\"tlsPinSha256\":\"abcd\"}",
                        "tlsPinSha256 must be a SHA-256 fingerprint (64 hex characters)"),
                List.of(
                        "{" + ok + ",\"tlsPinSha256\":\"" + "a".repeat(64) + "\"}",
                        "A certificate fingerprint can only be used with an https:// url"),
                List.of("{" + ok + ",\"apiKey\":\"" + "k".repeat(513) + "\"}", "apiKey must be at most 512 characters"),
                List.of(
                        "{" + ok + ",\"apiKey\":\"two\\nlines\"}",
                        "apiKey must not contain control characters or line breaks"),
                // With two mistakes, the address is reported first.
                List.of("{\"url\":\"ftp://host/x\",\"pollIntervalSeconds\":2}", badScheme));
        for (List<String> bad : cases) {
            assertRefused(() -> save(id, bad.get(0)), 400, bad.get(1), bad.get(0));
        }
        assertJson("{\"configured\":false}", get(id, "/config"));
        assertThat(auditDetails(id)).isEmpty();
    }

    @Test
    void aPinIsStoredAsPlainLowerCase() throws Exception {
        long id = app.createApplication("pinned");

        save(id, "{\"url\":\"https://127.0.0.1:1/health\",\"tlsPinSha256\":\"" + "AB:".repeat(31) + "AB\"}");

        assertThat(get(id, "/config").get("tlsPinSha256").asText()).isEqualTo("ab".repeat(32));
        assertThat(auditDetails(id).get(0)).contains("\"tls\":\"pinned\"");
    }

    @Test
    void monitoringStaysOnWhileTheApplicationIsOnline() throws Exception {
        long id = app.createApplication("online");
        save(id, "{\"url\":\"" + UNUSED + "\"}");
        app.ctx
                .getBean(com.bpl.orderapp.admin.status.ApplicationStatusStreakRepository.class)
                .save(new com.bpl.orderapp.admin.status.ApplicationStatusStreak(id, true, Instant.now()));

        HttpResponse<String> disabled = save(id, "{\"enabled\":false,\"url\":\"" + UNUSED + "\"}");
        HttpResponse<String> removed = app.send("DELETE", path(id, "/config"), admin, null);

        assertThat(disabled.statusCode()).isEqualTo(409);
        assertThat(disabled.body()).contains("Stop the application before turning off or removing health monitoring.");
        // Being online is reported before a bad address.
        assertThat(save(id, "{\"enabled\":false,\"url\":\"ftp://x\"}").statusCode())
                .isEqualTo(409);
        assertThat(removed.statusCode()).isEqualTo(409);
        assertThat(get(id, "/config").get("enabled").asBoolean()).isTrue();
    }

    @Test
    void removingAnswersNoContentAndIsAudited() throws Exception {
        long id = app.createApplication("removed");
        save(id, "{\"url\":\"" + UNUSED + "\"}");

        HttpResponse<String> first = app.send("DELETE", path(id, "/config"), admin, null);
        HttpResponse<String> second = app.send("DELETE", path(id, "/config"), admin, null);

        assertThat(first.statusCode()).isEqualTo(204);
        assertThat(second.statusCode()).isEqualTo(404);
        assertJson("{\"configured\":false}", get(id, "/config"));
        assertThat(auditDetails(id)).hasSize(2);
        assertJson(
                "{\"change\":\"health_config_removed\"}",
                JSON.readTree(auditDetails(id).get(1)));
    }

    @Test
    void testingReportsAUsableAnswerAndSavesNothing() throws Exception {
        long id = app.createApplication("tested");

        HttpResponse<String> response =
                app.send("POST", path(id, "/test"), admin, "{\"url\":\"" + targetUrl + "/health\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(keys(body))
                .containsExactly(
                        "ok",
                        "httpStatus",
                        "responseMs",
                        "status",
                        "error",
                        "sslNotAfter",
                        "sslDaysRemaining",
                        "snapshot");
        assertThat(body.get("ok").asBoolean()).isTrue();
        assertThat(body.get("status").asText()).isEqualTo("UP");
        assertThat(body.get("error").isNull()).isTrue();
        assertThat(body.get("sslNotAfter").isNull()).isTrue();
        // Empty parts of the snapshot are left out, unlike the empty fields around it.
        assertJson(SNAPSHOT, body.get("snapshot"));
        assertJson("{\"configured\":false}", get(id, "/config"));
        assertThat(auditDetails(id)).isEmpty();
    }

    @Test
    void testingAFailingAddressStillAnswers200() throws Exception {
        long id = app.createApplication("failing-test");

        HttpResponse<String> response =
                app.send("POST", path(id, "/test"), admin, "{\"url\":\"" + targetUrl + "/broken\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("ok").asBoolean()).isFalse();
        assertThat(body.get("httpStatus").asInt()).isEqualTo(500);
        assertThat(body.get("error").asText()).isEqualTo("HTTP 500");
        assertThat(body.get("snapshot").isNull()).isTrue();
    }

    @Test
    void aUserReadsOnlyAssignedApplicationsAndNeverTheSettings() throws Exception {
        long mine = app.createApplication("mine");
        long other = app.createApplication("other");
        app.assignApplication(app.createUser("viewer", "USER", false), mine);
        String viewer = app.login("viewer");

        assertThat(app.send("GET", path(mine, ""), viewer, null).statusCode()).isEqualTo(200);
        assertThat(app.send("GET", path(other, ""), viewer, null).statusCode()).isEqualTo(403);
        assertThat(app.send("GET", path(mine, "/config"), viewer, null).statusCode())
                .isEqualTo(403);
        assertThat(app.send("GET", path(999999, ""), admin, null).statusCode()).isEqualTo(404);
    }
}
