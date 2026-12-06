package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.watchtower.admin.log.ApplicationLogLine;
import com.watchtower.admin.log.ApplicationLogLineRepository;
import com.watchtower.admin.ssh.SshConnection;
import com.watchtower.admin.status.ApplicationStatusStreak;
import com.watchtower.admin.status.ApplicationStatusStreakRepository;
import com.watchtower.admin.status.ApplicationStatusTransition;
import com.watchtower.admin.status.ApplicationStatusTransitionRepository;
import com.watchtower.admin.support.TestApp;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What the application endpoints answer and record, as a browser sees it. Servers use addresses reserved
 * for documentation, and no test connects to one, except the connection test, which uses a local SSH server.
 */
class ApplicationEndpointsTest {

    private static final String APPS = "/api/v1/applications";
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

    /** The TEST-NET address would make a real check wait for the connect timeout. */
    @BeforeEach
    void noRealPowershellCheck() {
        PowerShellSyntaxCheck unchecked = org.mockito.Mockito.mock(PowerShellSyntaxCheck.class);
        org.mockito.Mockito.when(unchecked.check(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any()))
                .thenReturn(new PowerShellSyntaxCheck.Result(List.of(), false));
        Object target = org.springframework.test.util.AopTestUtils.getUltimateTargetObject(
                app.ctx.getBean(ApplicationController.class));
        org.springframework.test.util.ReflectionTestUtils.setField(target, "powershellCheck", unchecked);
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    private static ObjectNode body(String name) {
        return JSON.createObjectNode()
                .put("name", name)
                .put("serverIp", "192.0.2.7")
                .put("sshUsername", "ops")
                .put("sshPassword", "not-a-real-password")
                .put("sshHostKeyFingerprint", " SHA256:abc ")
                .put("startScript", "true")
                .put("stopScript", "true")
                .put("logScript", "true");
    }

    private static HttpResponse<String> send(String method, String path, ObjectNode body) throws Exception {
        return app.send(method, path, admin, body == null ? null : body.toString());
    }

    private static JsonNode get(String path) throws Exception {
        HttpResponse<String> response = send("GET", path, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    /** A save answers with nothing, or with a warning where ShellCheck is not installed. */
    private static void assertSaved(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body())
                .isIn("", "{\"warning\":\"Script validation unavailable: saved without checking.\"}");
    }

    private static long create(String name) throws Exception {
        assertSaved(send("POST", APPS, body(name)));
        return idOf(name);
    }

    private static long idOf(String name) throws Exception {
        for (JsonNode row : get(APPS)) {
            if (row.get("name").asText().equals(name)) {
                return row.get("id").asLong();
            }
        }
        throw new AssertionError("not listed: " + name);
    }

    private static List<String> keys(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    /** Each entry as "action|result|application name|detail". */
    private static List<String> audit(long id) {
        return app.ctx
                .getBean(JdbcTemplate.class)
                .query(
                        "select action_type, result, target_application_name, detail from audit_logs"
                                + " where target_application_id = ? order by id",
                        (rs, n) ->
                                rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|" + rs.getString(4),
                        id);
    }

    private static void setOnline(long id, boolean online, Instant since) {
        app.ctx.getBean(ApplicationStatusStreakRepository.class).save(new ApplicationStatusStreak(id, online, since));
    }

    @Test
    void creatingStoresTheDetailsAndIsAudited() throws Exception {
        long id = create("  created  ".trim());

        JsonNode details = get(APPS + "/" + id);

        assertThat(keys(details))
                .containsExactly(
                        "id",
                        "name",
                        "serverIp",
                        "sshPort",
                        "scriptType",
                        "sshUsername",
                        "sshHostKeyFingerprint",
                        "startScript",
                        "emailStartMessage",
                        "emailStopMessage",
                        "emailExternalOnlineMessage",
                        "emailExternalOfflineMessage",
                        "smsStartMessage",
                        "smsStopMessage",
                        "smsExternalOnlineMessage",
                        "smsExternalOfflineMessage",
                        "stopScript",
                        "logScript",
                        "online");
        JSONAssert.assertEquals(
                "{\"id\":" + id
                        + ",\"name\":\"created\",\"serverIp\":\"192.0.2.7\",\"sshPort\":22,\"scriptType\":\"BASH\",\"sshUsername\":\"ops\","
                        + "\"sshHostKeyFingerprint\":\"SHA256:abc\",\"startScript\":\"true\","
                        + "\"emailStartMessage\":null,\"emailStopMessage\":null,\"emailExternalOnlineMessage\":null,"
                        + "\"emailExternalOfflineMessage\":null,\"smsStartMessage\":null,\"smsStopMessage\":null,"
                        + "\"smsExternalOnlineMessage\":null,\"smsExternalOfflineMessage\":null,"
                        + "\"stopScript\":\"true\",\"logScript\":\"true\",\"online\":false}",
                details.toString(),
                JSONCompareMode.STRICT);
        String created = audit(id).stream()
                .filter(entry -> entry.startsWith("CREATE_APPLICATION|SUCCESS|created|"))
                .findFirst()
                .orElseThrow();
        // The detail is compared as JSON: the order of its keys is not fixed.
        JSONAssert.assertEquals(
                "{\"serverIp\":\"192.0.2.7\",\"sshPort\":22,\"scriptType\":\"BASH\"}",
                created.split("\\|", 4)[3],
                JSONCompareMode.STRICT);
    }

    @Test
    void namesAreTrimmedAndUniqueWithoutCase() throws Exception {
        assertSaved(send("POST", APPS, body("  Unique Name  ")));

        HttpResponse<String> again = send("POST", APPS, body("unique name"));

        assertThat(idOf("Unique Name")).isPositive();
        assertThat(again.statusCode()).isEqualTo(409);
        assertThat(again.body()).contains("An application with this name already exists: unique name");
    }

    @Test
    void theListHasTheseFieldsAndShowsAStartTimeOnlyWhileOnline() throws Exception {
        long id = create("listed");

        JsonNode offline = row(id);
        setOnline(id, true, Instant.parse("2026-01-02T03:04:05Z"));
        JsonNode online = row(id);

        assertThat(keys(offline)).containsExactly("id", "name", "groupName", "online", "startedAt");
        assertThat(offline.toString())
                .isEqualTo("{\"id\":" + id
                        + ",\"name\":\"listed\",\"groupName\":null,\"online\":false,\"startedAt\":null}");
        assertThat(online.get("startedAt").asText()).isEqualTo("2026-01-02T03:04:05Z");
    }

    private static JsonNode row(long id) throws Exception {
        for (JsonNode row : get(APPS)) {
            if (row.get("id").asLong() == id) {
                return row;
            }
        }
        throw new AssertionError("not listed: " + id);
    }

    @Test
    void aUserSeesOnlyAssignedApplications() throws Exception {
        long mine = create("assigned-one");
        create("not-assigned");
        app.assignApplication(app.createUser("limited", "USER", false), mine);

        HttpResponse<String> response = app.send("GET", APPS, app.login("limited"), null);

        JsonNode rows = JSON.readTree(response.body());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("id").asLong()).isEqualTo(mine);
    }

    @Test
    void statsAddUpTimeOnlineAndOffline() throws Exception {
        long id = create("with-history");
        Instant created = Instant.now().minusSeconds(1000).truncatedTo(ChronoUnit.SECONDS);
        app.ctx
                .getBean(JdbcTemplate.class)
                .update("update applications set created_at = ? where id = ?", created.toEpochMilli(), id);
        var transitions = app.ctx.getBean(ApplicationStatusTransitionRepository.class);
        transitions.save(new ApplicationStatusTransition(id, true, created.plusSeconds(100)));
        transitions.save(new ApplicationStatusTransition(id, false, created.plusSeconds(400)));

        JsonNode stats = get(APPS + "/" + id + "/stats");

        assertThat(keys(stats))
                .containsExactly(
                        "createdAt",
                        "totalUptimeSeconds",
                        "totalDowntimeSeconds",
                        "currentlyOnline",
                        "currentStreakStartedAt",
                        "lastRanAt",
                        "lastWentOnlineAt",
                        "lastWentOfflineAt",
                        "recentTransitions");
        assertThat(stats.get("createdAt").asText()).isEqualTo(created.toString());
        assertThat(stats.get("totalUptimeSeconds").asLong()).isEqualTo(300);
        // 100 seconds before the first start, and everything since the stop.
        assertThat(stats.get("totalDowntimeSeconds").asLong()).isBetween(700L, 760L);
        assertThat(stats.get("currentlyOnline").asBoolean()).isFalse();
        assertThat(stats.get("lastRanAt").isNull()).isTrue();
        assertThat(stats.get("lastWentOnlineAt").asText())
                .isEqualTo(created.plusSeconds(100).toString());
        assertThat(stats.get("recentTransitions").toString())
                .isEqualTo("[{\"online\":false,\"at\":\"" + created.plusSeconds(400) + "\"},{\"online\":true,\"at\":\""
                        + created.plusSeconds(100) + "\"}]");
    }

    @Test
    void statsCountTheTimeStillOnline() throws Exception {
        long id = create("still-online");
        Instant created = Instant.now().minusSeconds(1000).truncatedTo(ChronoUnit.SECONDS);
        app.ctx
                .getBean(JdbcTemplate.class)
                .update("update applications set created_at = ? where id = ?", created.toEpochMilli(), id);
        app.ctx
                .getBean(ApplicationStatusTransitionRepository.class)
                .save(new ApplicationStatusTransition(id, true, created.plusSeconds(100)));
        setOnline(id, true, created.plusSeconds(100));

        JsonNode stats = get(APPS + "/" + id + "/stats");

        assertThat(stats.get("totalUptimeSeconds").asLong()).isBetween(900L, 960L);
        assertThat(stats.get("totalDowntimeSeconds").asLong()).isEqualTo(100);
        assertThat(stats.get("currentlyOnline").asBoolean()).isTrue();
        assertThat(stats.get("currentStreakStartedAt").asText())
                .isEqualTo(created.plusSeconds(100).toString());
    }

    @Test
    void logLinesKeepTheirSnakeCaseNames() throws Exception {
        long id = create("with-logs");
        var lines = app.ctx.getBean(ApplicationLogLineRepository.class);
        lines.save(new ApplicationLogLine(id, 2, "second", Instant.parse("2026-01-01T00:00:02Z")));
        lines.save(new ApplicationLogLine(id, 1, "first", Instant.parse("2026-01-01T00:00:01Z")));

        JsonNode body = get(APPS + "/" + id + "/logs");

        assertThat(body.toString())
                .isEqualTo("[{\"line_number\":1,\"content\":\"first\",\"captured_at\":\"2026-01-01T00:00:01Z\"},"
                        + "{\"line_number\":2,\"content\":\"second\",\"captured_at\":\"2026-01-01T00:00:02Z\"}]");
    }

    @Test
    void unknownApplicationsAreNotFound() throws Exception {
        for (String rest : List.of("/999999", "/999999/stats", "/999999/logs")) {
            assertThat(send("GET", APPS + rest, null).statusCode()).as(rest).isEqualTo(404);
        }
    }

    private record Bad(Consumer<ObjectNode> change, String message) {}

    @Test
    void badInputIsRefusedWithTheseMessagesInThisOrder() throws Exception {
        String address = "serverIp must be a valid IPv4 address";
        List<Bad> cases = List.of(
                new Bad(b -> b.put("name", 5), "name must be text"),
                new Bad(b -> b.put("name", " "), "Name is required"),
                new Bad(b -> b.put("name", "n".repeat(65)), "Name must be at most 64 characters, on one line"),
                new Bad(b -> b.put("name", "a/b"), "Name must not be . or .. or contain / "),
                new Bad(b -> b.put("serverIp", "256.0.0.1"), address),
                new Bad(b -> b.put("sshUsername", "two words"), "SSH username must not contain spaces"),
                new Bad(b -> b.remove("sshPassword"), "SSH password is required"),
                new Bad(b -> b.remove("startScript"), "Start script is required"),
                new Bad(b -> b.remove("stopScript"), "Stop script is required"),
                new Bad(b -> b.remove("logScript"), "Log script is required"),
                new Bad(b -> b.put("smsStopMessage", "s".repeat(161)), "SMS message templates must be 160 characters"),
                new Bad(
                        b -> b.put("emailStopMessage", "e".repeat(5001)),
                        "Email message templates must be 5000 characters or fewer"),
                new Bad(b -> b.put("sshHostKeyFingerprint", "f".repeat(201)), "SSH host key fingerprint is not valid"),
                new Bad(b -> b.remove("sshHostKeyFingerprint"), "SSH host key fingerprint is required: run Test"),
                // With two mistakes, the earlier check wins.
                new Bad(b -> b.put("name", " ").put("serverIp", "x"), "Name is required"),
                new Bad(b -> b.put("serverIp", "x").put("sshUsername", " "), address),
                new Bad(
                        b -> b.put("smsStopMessage", "s".repeat(161)).put("emailStopMessage", "e".repeat(5001)),
                        "SMS message templates"));
        for (Bad bad : cases) {
            ObjectNode request = body("refused");
            bad.change().accept(request);
            HttpResponse<String> response = send("POST", APPS, request);
            assertThat(response.statusCode()).as(bad.message()).isEqualTo(400);
            assertThat(response.body()).contains(bad.message());
        }
        assertThat(get(APPS).toString()).doesNotContain("\"refused\"");
    }

    @Test
    void connectionTestChecksTheAddressFirst() throws Exception {
        HttpResponse<String> response =
                send("POST", APPS + "/test-connection", JSON.createObjectNode().put("serverIp", "somewhere"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("serverIp must be a valid IPv4 address");
    }

    @Test
    void editingKeepsABlankPasswordAndFingerprint() throws Exception {
        long id = create("edited");
        var applications = app.ctx.getBean(ApplicationRepository.class);
        String storedPassword = applications.findById(id).orElseThrow().getSshPasswordEnc();
        ObjectNode change = body("edited-renamed");
        change.put("sshPassword", "").put("sshHostKeyFingerprint", "").put("smsStopMessage", "bye");

        assertSaved(send("PUT", APPS + "/" + id, change));

        Application stored = applications.findById(id).orElseThrow();
        assertThat(stored.getName()).isEqualTo("edited-renamed");
        assertThat(stored.getSshPasswordEnc()).isEqualTo(storedPassword);
        assertThat(stored.getSshHostKeyFingerprint()).isEqualTo("SHA256:abc");
        assertThat(stored.getSmsStopMessage()).isEqualTo("bye");
        assertThat(audit(id)).anyMatch(entry -> entry.startsWith("UPDATE_APPLICATION|SUCCESS|"));
    }

    @Test
    void aNewAddressNeedsThePasswordAgain() throws Exception {
        long id = create("moved");
        ObjectNode change = body("moved");
        change.put("serverIp", "192.0.2.8").put("sshPassword", "");

        HttpResponse<String> response = send("PUT", APPS + "/" + id, change);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("The server address or port changed. Enter the SSH password again.");
        assertThat(get(APPS + "/" + id).get("serverIp").asText()).isEqualTo("192.0.2.7");
    }

    @Test
    void aNewFingerprintNeedsThePasswordAgain() throws Exception {
        long id = create("rekeyed");
        var applications = app.ctx.getBean(ApplicationRepository.class);
        ObjectNode change = body("rekeyed");
        change.put("sshHostKeyFingerprint", "SHA256:other").put("sshPassword", "");

        HttpResponse<String> response = send("PUT", APPS + "/" + id, change);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("The server's host key changed. Enter the SSH password again.");
        assertThat(applications.findById(id).orElseThrow().getSshHostKeyFingerprint())
                .isNotEqualTo("SHA256:other");

        // The same fingerprint sent back unchanged needs no password.
        ObjectNode same = body("rekeyed");
        same.put(
                        "sshHostKeyFingerprint",
                        applications.findById(id).orElseThrow().getSshHostKeyFingerprint())
                .put("sshPassword", "");
        assertSaved(send("PUT", APPS + "/" + id, same));

        ObjectNode withPassword = body("rekeyed");
        withPassword.put("sshHostKeyFingerprint", "SHA256:other").put("sshPassword", "pw");
        assertSaved(send("PUT", APPS + "/" + id, withPassword));
    }

    private static String portOf(long id) throws Exception {
        // toString(), so a port sent back as text would not pass.
        return get(APPS + "/" + id).get("sshPort").toString();
    }

    @Test
    void creatingWithoutAPortStores22() throws Exception {
        long id = create("port-default");

        assertThat(portOf(id)).isEqualTo("22");
    }

    @Test
    void creatingWithAPortStoresIt() throws Exception {
        assertSaved(send("POST", APPS, body("port-given").put("sshPort", "10023")));

        assertThat(portOf(idOf("port-given"))).isEqualTo("10023");
    }

    @Test
    void portIsValidated() throws Exception {
        assertSaved(send("POST", APPS, body("port-spaced").put("sshPort", " 10023 ")));
        assertSaved(send("POST", APPS, body("port-leading-zero").put("sshPort", "022")));
        assertThat(portOf(idOf("port-spaced"))).isEqualTo("10023");
        assertThat(portOf(idOf("port-leading-zero"))).isEqualTo("22");
        assertSaved(send("POST", APPS, body("port-blank").put("sshPort", "   ")));
        assertSaved(send("POST", APPS, body("port-highest").put("sshPort", "65535")));
        assertThat(portOf(idOf("port-blank"))).isEqualTo("22");
        assertThat(portOf(idOf("port-highest"))).isEqualTo("65535");

        long id = create("port-checked");
        for (String bad : List.of("0", "65536", "70000", "+22", "-1", "abc", "1 2", "999999999999", "٢٢")) {
            List<HttpResponse<String>> responses = List.of(
                    send("POST", APPS, body("port-refused").put("sshPort", bad)),
                    send("PUT", APPS + "/" + id, body("port-checked").put("sshPort", bad)),
                    send("POST", APPS + "/test-connection", body("port-refused").put("sshPort", bad)));
            for (HttpResponse<String> response : responses) {
                assertThat(response.statusCode()).as(bad).isEqualTo(400);
                assertThat(response.body()).as(bad).contains("SSH port must be a number from 1 to 65535");
            }
        }
        assertThat(portOf(id)).isEqualTo("22");
    }

    private static String scriptTypeOf(long id) throws Exception {
        return get(APPS + "/" + id).get("scriptType").asText();
    }

    private static final String SCRIPT_TYPE_ERROR = "Script type must be BASH, POWERSHELL or CMD";

    @Test
    void creatingWithoutAScriptTypeStoresBash() throws Exception {
        long id = create("type-default");

        assertThat(scriptTypeOf(id)).isEqualTo("BASH");
    }

    @Test
    void updatingWithoutAScriptTypeKeepsIt() throws Exception {
        HttpResponse<String> created = send("POST", APPS, body("type-kept").put("scriptType", "POWERSHELL"));
        assertThat(created.statusCode()).isEqualTo(200);
        long id = idOf("type-kept");

        assertThat(send("PUT", APPS + "/" + id, body("type-kept")).statusCode()).isEqualTo(200);
        assertThat(scriptTypeOf(id)).isEqualTo("POWERSHELL");
        assertThat(send("PUT", APPS + "/" + id, body("type-kept").put("scriptType", "  "))
                        .statusCode())
                .isEqualTo(200);
        assertThat(scriptTypeOf(id)).isEqualTo("POWERSHELL");
    }

    @Test
    void scriptTypeIsValidated() throws Exception {
        HttpResponse<String> spaced = send("POST", APPS, body("type-spaced").put("scriptType", " powershell "));
        assertThat(spaced.statusCode()).isEqualTo(200);
        assertThat(spaced.body())
                .contains("PowerShell scripts could not be checked on the server: saved without checking.");
        assertThat(send("POST", APPS, body("type-cmd").put("scriptType", "cmd")).statusCode())
                .isEqualTo(200);
        assertThat(scriptTypeOf(idOf("type-spaced"))).isEqualTo("POWERSHELL");
        assertThat(scriptTypeOf(idOf("type-cmd"))).isEqualTo("CMD");

        long id = create("type-checked");
        for (String bad : List.of("pwsh", "sh", "BASH2", "POWER SHELL")) {
            List<HttpResponse<String>> responses = List.of(
                    send("POST", APPS, body("type-refused").put("scriptType", bad)),
                    send("PUT", APPS + "/" + id, body("type-checked").put("scriptType", bad)));
            for (HttpResponse<String> response : responses) {
                assertThat(response.statusCode()).as(bad).isEqualTo(400);
                assertThat(response.body()).as(bad).contains(SCRIPT_TYPE_ERROR);
            }
        }
        assertThat(scriptTypeOf(id)).isEqualTo("BASH");
    }

    @Test
    void aNewAddressOrPortNeedsANewTestConnection() throws Exception {
        long id = create("moved-untested");
        for (ObjectNode change : List.of(
                body("moved-untested").put("serverIp", "192.0.2.9"),
                body("moved-untested").put("sshPort", "2200"))) {
            change.put("sshPassword", "another-password").put("sshHostKeyFingerprint", "");

            HttpResponse<String> response = send("PUT", APPS + "/" + id, change);

            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(response.body())
                    .contains(
                            "The server address or port changed. Run Test Connection to confirm the server's host key.");
        }
        assertThat(get(APPS + "/" + id).get("serverIp").asText()).isEqualTo("192.0.2.7");
        assertThat(portOf(id)).isEqualTo("22");

        // Same address and port: a blank fingerprint still keeps the stored one.
        assertSaved(send("PUT", APPS + "/" + id, body("moved-untested").put("sshHostKeyFingerprint", "")));
    }

    @Test
    void changingThePortNeedsThePasswordAgain() throws Exception {
        long id = create("port-moved");
        ObjectNode change = body("port-moved");
        change.put("sshPort", "2222").put("sshPassword", "");

        HttpResponse<String> response = send("PUT", APPS + "/" + id, change);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("The server address or port changed. Enter the SSH password again.");
        assertThat(portOf(id)).isEqualTo("22");

        assertSaved(send("PUT", APPS + "/" + id, change.put("sshPassword", "another-password")));
        assertThat(portOf(id)).isEqualTo("2222");
    }

    @Test
    void testConnectionUsesThePort() throws Exception {
        SshServer server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setPort(0); // any free port, never 22
        server.setKeyPairProvider(new SimpleGeneratorHostKeyProvider());
        server.setPasswordAuthenticator((user, password, session) -> "ops".equals(user) && "secret".equals(password));
        server.start();
        try {
            String port = String.valueOf(server.getPort());
            String expected = new SshConnection().readHostKeyFingerprint("127.0.0.1", server.getPort(), "ops");
            ObjectNode request = JSON.createObjectNode()
                    .put("serverIp", "127.0.0.1")
                    .put("sshPort", port)
                    .put("sshUsername", "ops");

            HttpResponse<String> response = send("POST", APPS + "/test-connection", request);

            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            JsonNode answer = JSON.readTree(response.body());
            assertThat(answer.get("status").asText()).isEqualTo("CONFIRM_HOST_KEY");
            assertThat(answer.get("fingerprint").asText()).isEqualTo(expected);

            request.put("sshPassword", "secret").put("sshHostKeyFingerprint", expected);
            response = send("POST", APPS + "/test-connection", request);

            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            JsonNode okAnswer = JSON.readTree(response.body());
            assertThat(okAnswer.get("status").asText()).isEqualTo("OK");
            assertThat(okAnswer.get("serverOs").asText()).isEqualTo("UNKNOWN");
            String detail = app.ctx
                    .getBean(JdbcTemplate.class)
                    .queryForObject(
                            "select detail from audit_logs where action_type = 'TEST_CONNECTION'"
                                    + " and result = 'SUCCESS' order by id desc limit 1",
                            String.class);
            JSONAssert.assertEquals(
                    "{\"serverIp\":\"127.0.0.1\",\"sshPort\":" + port + ",\"sshUsername\":\"ops\"}",
                    detail,
                    JSONCompareMode.STRICT);
        } finally {
            server.stop(true);
        }
    }

    @Test
    void testConnectionReportsTheServerOs() throws Exception {
        assertThat(osReportedBy(Map.of("uname -s", new String[] {"Linux\n", "0"})))
                .isEqualTo("LINUX");
        assertThat(osReportedBy(Map.of(
                        "uname -s", new String[] {"", "127"},
                        "cmd /c ver", new String[] {"\r\nMicrosoft Windows [Version 10.0.14393]\r\n", "0"})))
                .isEqualTo("WINDOWS");
    }

    private String osReportedBy(Map<String, String[]> answers) throws Exception {
        SshServer server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setPort(0);
        server.setKeyPairProvider(new SimpleGeneratorHostKeyProvider());
        server.setPasswordAuthenticator((user, password, session) -> "ops".equals(user) && "secret".equals(password));
        server.setCommandFactory((channel, name) -> new CannedCommand(answers.get(name)));
        server.start();
        try {
            String fingerprint = new SshConnection().readHostKeyFingerprint("127.0.0.1", server.getPort(), "ops");
            ObjectNode request = JSON.createObjectNode()
                    .put("serverIp", "127.0.0.1")
                    .put("sshPort", String.valueOf(server.getPort()))
                    .put("sshUsername", "ops")
                    .put("sshPassword", "secret")
                    .put("sshHostKeyFingerprint", fingerprint);
            HttpResponse<String> response = send("POST", APPS + "/test-connection", request);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            return JSON.readTree(response.body()).get("serverOs").asText();
        } finally {
            server.stop(true);
        }
    }

    /** Answers with a fixed output and exit code; an unknown command gets exit 127. */
    private static final class CannedCommand implements org.apache.sshd.server.command.Command {
        private final String[] answer;
        private java.io.OutputStream out;
        private org.apache.sshd.server.ExitCallback exit;

        CannedCommand(String[] answer) {
            this.answer = answer == null ? new String[] {"", "127"} : answer;
        }

        @Override
        public void setInputStream(java.io.InputStream in) {}

        @Override
        public void setOutputStream(java.io.OutputStream out) {
            this.out = out;
        }

        @Override
        public void setErrorStream(java.io.OutputStream err) {}

        @Override
        public void setExitCallback(org.apache.sshd.server.ExitCallback exit) {
            this.exit = exit;
        }

        @Override
        public void start(org.apache.sshd.server.channel.ChannelSession channel, org.apache.sshd.server.Environment env)
                throws java.io.IOException {
            out.write(answer[0].getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.flush();
            exit.onExit(Integer.parseInt(answer[1]));
        }

        @Override
        public void destroy(org.apache.sshd.server.channel.ChannelSession channel) {}
    }

    @Test
    void whileOnlineEditingAndDeletingAreRefusedWithAnEmptyBody() throws Exception {
        long id = create("busy-online");
        setOnline(id, true, Instant.now());

        HttpResponse<String> edit = send("PUT", APPS + "/" + id, JSON.createObjectNode());
        HttpResponse<String> delete = send("DELETE", APPS + "/" + id, null);

        assertThat(edit.statusCode()).isEqualTo(403);
        assertThat(edit.body()).isEmpty();
        assertThat(delete.statusCode()).isEqualTo(409);
        assertThat(delete.body()).isEmpty();
    }

    @Test
    void deletingIsAuditedWithTheName() throws Exception {
        long id = create("deleted");

        HttpResponse<String> response = send("DELETE", APPS + "/" + id, null);

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(send("GET", APPS + "/" + id, null).statusCode()).isEqualTo(404);
        assertThat(audit(id)).last().isEqualTo("DELETE_APPLICATION|SUCCESS|deleted|{}");
    }

    @Test
    void startingNeedsHealthMonitoring() throws Exception {
        long id = create("unmonitored");

        for (String action : List.of("/start", "/stop")) {
            HttpResponse<String> response = send("POST", APPS + "/" + id + action, null);
            assertThat(response.statusCode()).as(action).isEqualTo(409);
            assertThat(response.body())
                    .contains("Set up health monitoring for this application before starting or stopping it.");
        }
    }
}
