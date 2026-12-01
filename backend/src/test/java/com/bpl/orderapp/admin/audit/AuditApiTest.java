package com.bpl.orderapp.admin.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.bpl.orderapp.admin.support.TestApp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.mock.web.MockHttpServletRequest;

/** The exact JSON of audit entries, from the API and from the live feed. The browser depends on it. */
class AuditApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();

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

    private static AuditWriter writer() {
        return app.ctx.getBean(AuditWriter.class);
    }

    private static String get(String query) throws Exception {
        HttpResponse<String> response = app.send("GET", "/api/v1/audit-logs" + query, admin, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return response.body();
    }

    private static long idOfFirstItem(String page) throws Exception {
        return JSON.readTree(page).get("items").get(0).get("id").asLong();
    }

    @Test
    void emptyValuesAreSentAsNullAndNotLeftOut() throws Exception {
        Instant when = Instant.parse("2001-02-03T04:05:06Z");
        writer().writeAt(when, "LOGOUT", "nobody", "USER", null, "SUCCESS");

        String page = get("?from=" + when + "&to=" + when);

        JSONAssert.assertEquals("""
                {"page":0,"size":20,"total":1,"totalPages":1,"items":[{
                  "id":%d,"timestamp":"2001-02-03T04:05:06Z","actorUsername":"nobody","actorRole":"USER",
                  "actionType":"LOGOUT","targetApplicationId":null,"targetApplicationName":null,
                  "targetUserId":null,"detail":{},"result":"SUCCESS","sourceIp":null}]}
                """.formatted(idOfFirstItem(page)), page, JSONCompareMode.STRICT);
    }

    @Test
    void aFullEntryKeepsEveryFieldAndDropsSecrets() throws Exception {
        long applicationId = app.createApplication("audited");
        UUID userId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.7");

        writer().write(
                        "UPDATE_APPLICATION",
                        "someone",
                        "ADMIN",
                        applicationId,
                        null,
                        userId,
                        Map.of(
                                "change", "kept",
                                "password", "secret-1",
                                "password_hash", "secret-2",
                                "temporaryPassword", "secret-3",
                                "ssh_password_enc", "secret-4"),
                        "FAILURE",
                        request);

        String page = get("?applicationId=" + applicationId);
        JsonNode item = JSON.readTree(page).get("items").get(0);

        JSONAssert.assertEquals(
                """
                {"id":%d,"timestamp":"%s","actorUsername":"someone","actorRole":"ADMIN",
                 "actionType":"UPDATE_APPLICATION","targetApplicationId":%d,"targetApplicationName":"audited",
                 "targetUserId":"%s","detail":{"change":"kept"},"result":"FAILURE","sourceIp":"198.51.100.7"}
                """.formatted(item.get("id").asLong(), item.get("timestamp").asText(), applicationId, userId),
                item.toString(),
                JSONCompareMode.STRICT);
        assertThat(Instant.parse(item.get("timestamp").asText())).isBeforeOrEqualTo(Instant.now());
    }

    @Test
    void theLiveFeedSendsTheSameShape() throws Exception {
        Instant when = Instant.parse("2002-02-03T04:05:06Z");
        TestApp.Stomp socket = app.stomp(admin);
        socket.subscribe("/topic/audit-log");

        writer().writeAt(when, "LOGOUT", "live-viewer", "USER", Map.of("note", "hello"), "SUCCESS");

        String frame = socket.frames.poll(5, TimeUnit.SECONDS);
        assertThat(frame).startsWith("MESSAGE");
        String body = frame.substring(frame.indexOf("\n\n") + 2).replace("\0", "");
        JSONAssert.assertEquals(
                """
                {"id":%d,"timestamp":"2002-02-03T04:05:06Z","actorUsername":"live-viewer","actorRole":"USER",
                 "actionType":"LOGOUT","targetApplicationId":null,"targetApplicationName":null,
                 "targetUserId":null,"detail":{"note":"hello"},"result":"SUCCESS","sourceIp":null}
                """.formatted(idOfFirstItem(get("?from=" + when + "&to=" + when))), body, JSONCompareMode.STRICT);
    }

    @Test
    void pageAndSizeAreKeptWithinLimits() throws Exception {
        assertThat(JSON.readTree(get("?size=0")).get("size").asInt()).isEqualTo(1);
        assertThat(JSON.readTree(get("?size=10000")).get("size").asInt()).isEqualTo(500);
        assertThat(JSON.readTree(get("?page=-3")).get("page").asInt()).isZero();
    }

    @Test
    void aBadTimeIsRefusedWithAnExplanation() throws Exception {
        HttpResponse<String> response = app.send("GET", "/api/v1/audit-logs?from=yesterday", admin, null);

        assertThat(response.statusCode()).isEqualTo(400);
        JSONAssert.assertEquals(
                "{\"code\":\"VALIDATION_FAILED\",\"detail\":\"from must be an ISO-8601 instant,"
                        + " e.g. 2026-09-13T00:00:00Z, between years 1970 and 9999\"}",
                response.body(),
                JSONCompareMode.LENIENT);
    }

    @Test
    void anOrdinaryUserMayNotReadTheAuditLog() throws Exception {
        app.createUser("plain-user", "USER", false);

        HttpResponse<String> response = app.send("GET", "/api/v1/audit-logs", app.login("plain-user"), null);

        assertThat(response.statusCode()).isEqualTo(403);
    }
}
