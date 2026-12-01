package com.bpl.orderapp.admin.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.bpl.orderapp.admin.support.TestApp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.jdbc.core.JdbcTemplate;

/** What the user endpoints answer and record, as a browser sees it. Each test uses its own accounts. */
class UserEndpointsTest {

    private static final String USERS = "/api/v1/users";
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    static Path dir;

    private static TestApp app;
    private static String sysAdmin;
    private static String plainAdmin;
    private static long firstApp;
    private static long secondApp;

    @BeforeAll
    static void start() throws Exception {
        app = new TestApp(dir);
        sysAdmin = app.login("admin");
        app.createUser("limited-admin", "ADMIN", false);
        plainAdmin = app.login("limited-admin");
        firstApp = app.createApplication("first");
        secondApp = app.createApplication("second");
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    private static String newUser(String name, String role, String assigned) {
        return "{\"username\":\"" + name + "\",\"fullName\":\"  Full Name  \",\"role\":\"" + role + "\",\"email\":\""
                + name + "@example.com\",\"phoneNumber\":\"8801712345678\",\"assignedApplicationIds\":" + assigned
                + "}";
    }

    private static JsonNode create(String cookie, String path, String body) throws Exception {
        HttpResponse<String> response = app.send("POST", path, cookie, body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static JsonNode listed(String name) throws Exception {
        for (JsonNode row : JSON.readTree(app.send("GET", USERS, sysAdmin, null).body())) {
            if (row.get("username").asText().equals(name)) {
                return row;
            }
        }
        return null;
    }

    private static List<Long> assignments(String name) throws Exception {
        List<Long> ids = new ArrayList<>();
        listed(name).get("assignedApplicationIds").forEach(id -> ids.add(id.asLong()));
        return ids;
    }

    /** Each entry as "action|actor|role|result|detail". */
    private static List<String> audit(UUID target) {
        return app.ctx
                .getBean(JdbcTemplate.class)
                .query(
                        "select action_type, actor_username, actor_role, result, detail from audit_logs"
                                + " where target_user_id = ? order by id",
                        (rs, n) -> rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|"
                                + rs.getString(4) + "|" + rs.getString(5),
                        target.toString());
    }

    private static void assertAudit(String entry, String prefix, String detail) throws Exception {
        assertThat(entry).startsWith(prefix + "|");
        JSONAssert.assertEquals(detail, entry.substring(prefix.length() + 1), JSONCompareMode.STRICT);
    }

    private static UUID idOf(JsonNode node) {
        return UUID.fromString(node.get("id").asText());
    }

    @Test
    void creatingAnswersWithTheTemporaryPasswordAndIsAudited() throws Exception {
        JsonNode created = create(sysAdmin, USERS, newUser("created", "USER", "[" + firstApp + "]"));

        assertThat(created.properties()).hasSize(4);
        assertThat(created.get("username").asText()).isEqualTo("created");
        assertThat(created.get("role").asText()).isEqualTo("USER");
        assertThat(created.get("temporaryPassword").asText()).matches("[A-Za-z0-9_-]{32}");
        List<String> entries = audit(idOf(created));
        assertThat(entries).hasSize(1);
        assertAudit(
                entries.get(0),
                "CREATE_USER|admin|SYS_ADMIN|SUCCESS",
                "{\"username\":\"created\",\"fullName\":\"Full Name\",\"role\":\"USER\",\"email\":"
                        + "\"created@example.com\",\"phoneNumber\":\"8801712345678\",\"assignedApplicationIds\":["
                        + firstApp + "]}");
    }

    @Test
    void theListHasTheseFieldsAndNoPasswordHash() throws Exception {
        UUID id = idOf(create(sysAdmin, USERS, newUser("listed", "USER", "[" + secondApp + "]")));

        JsonNode row = listed("listed");

        String createdAt = row.get("created_at").asText();
        assertThat(java.time.Instant.parse(createdAt)).isNotNull();
        JSONAssert.assertEquals(
                "{\"id\":\"" + id + "\",\"username\":\"listed\",\"full_name\":\"Full Name\",\"role\":\"USER\","
                        + "\"email\":\"listed@example.com\",\"phone_number\":\"8801712345678\","
                        + "\"must_change_password\":true,\"created_at\":\"" + createdAt
                        + "\",\"assignedApplicationIds\":[" + secondApp + "],\"online\":false}",
                row.toString(),
                JSONCompareMode.STRICT);
        List<String> names = new ArrayList<>();
        row.fieldNames().forEachRemaining(names::add);
        assertThat(names)
                .containsExactly(
                        "id",
                        "username",
                        "full_name",
                        "role",
                        "email",
                        "phone_number",
                        "must_change_password",
                        "created_at",
                        "assignedApplicationIds",
                        "online");
    }

    @Test
    void theListKeepsEmptyValuesAsNull() throws Exception {
        app.createUser("no-phone", "USER", false);

        JsonNode row = listed("no-phone");

        assertThat(row.has("phone_number")).isTrue();
        assertThat(row.get("phone_number").isNull()).isTrue();
        assertThat(row.get("assignedApplicationIds")).isEmpty();
    }

    @Test
    void assignmentsAreStoredForUsersOnly() throws Exception {
        create(sysAdmin, USERS + "/create-admin", newUser("new-admin", "ADMIN", "[" + firstApp + "]"));

        assertThat(assignments("new-admin")).isEmpty();
    }

    @Test
    void creatingAnAdminIsAuditedAsCreateAdmin() throws Exception {
        UUID id = idOf(create(sysAdmin, USERS + "/create-admin", newUser("audited-admin", "ADMIN", "null")));

        assertThat(audit(id)).singleElement().asString().startsWith("CREATE_ADMIN|admin|SYS_ADMIN|SUCCESS|");
        assertThat(audit(id).get(0)).contains("\"assignedApplicationIds\":[]");
    }

    @Test
    void createAdminRefusesTheUserRole() throws Exception {
        HttpResponse<String> response =
                app.send("POST", USERS + "/create-admin", sysAdmin, newUser("not-admin", "USER", "null"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("role must be ADMIN or SYS_ADMIN");
        assertThat(listed("not-admin")).isNull();
    }

    @Test
    void anAdminMayCreateUsersOnly() throws Exception {
        JsonNode created = create(plainAdmin, USERS, newUser("by-admin", "USER", "null"));
        HttpResponse<String> refused = app.send("POST", USERS, plainAdmin, newUser("sneaky", "ADMIN", "null"));

        assertThat(audit(idOf(created)).get(0)).startsWith("CREATE_USER|limited-admin|ADMIN|");
        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(refused.body()).contains("\"code\":\"ACCESS_DENIED\"");
    }

    @Test
    void anAdminMayNotChangeResetOrDeleteAnAdmin() throws Exception {
        UUID target = app.createUser("protected", "ADMIN", false);

        assertThat(app.send("PUT", USERS + "/" + target, plainAdmin, "{\"fullName\":\"x\"}")
                        .statusCode())
                .isEqualTo(403);
        assertThat(app.send("POST", USERS + "/" + target + "/reset-password", plainAdmin, null)
                        .statusCode())
                .isEqualTo(403);
        assertThat(app.send("DELETE", USERS + "/" + target, plainAdmin, null).statusCode())
                .isEqualTo(403);
        assertThat(listed("protected")).isNotNull();
        assertThat(audit(target)).isEmpty();
    }

    @Test
    void anUnknownApplicationIsRefusedAndNoAccountIsMade() throws Exception {
        HttpResponse<String> response = app.send("POST", USERS, sysAdmin, newUser("ghost", "USER", "[999999]"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("assignedApplicationIds contains an unknown application");
        assertThat(listed("ghost")).isNull();
    }

    @Test
    void anUpdateAuditsOnlyWhatChanged() throws Exception {
        UUID id = idOf(create(sysAdmin, USERS, newUser("changing", "USER", "[" + firstApp + "]")));

        HttpResponse<String> response = app.send(
                "PUT",
                USERS + "/" + id,
                sysAdmin,
                "{\"username\":\"changed\",\"fullName\":\" Other Name \",\"role\":\"USER\",\"email\":"
                        + "\"changed@example.com\",\"phoneNumber\":\"\",\"assignedApplicationIds\":[" + secondApp
                        + "]}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEmpty();
        List<String> entries = audit(id);
        assertThat(entries).hasSize(2);
        assertAudit(
                entries.get(1),
                "UPDATE_USER|admin|SYS_ADMIN|SUCCESS",
                "{\"oldUsername\":\"changing\",\"newUsername\":\"changed\",\"oldFullName\":\"Full Name\","
                        + "\"newFullName\":\"Other Name\",\"oldEmail\":\"changing@example.com\",\"newEmail\":"
                        + "\"changed@example.com\",\"oldPhoneNumber\":\"8801712345678\",\"newPhoneNumber\":\"\","
                        + "\"assignedApplications\":[\"" + secondApp + ":second\"],\"unassignedApplications\":[\""
                        + firstApp + ":first\"]}");
        assertThat(listed("changed").get("phone_number").isNull()).isTrue();
        assertThat(assignments("changed")).containsExactly(secondApp);
    }

    @Test
    void anUpdateThatChangesNothingIsNotAudited() throws Exception {
        UUID id = idOf(create(sysAdmin, USERS, newUser("same", "USER", "null")));

        HttpResponse<String> response = app.send("PUT", USERS + "/" + id, sysAdmin, "{\"role\":\"USER\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(audit(id)).hasSize(1);
    }

    @Test
    void anEmptyUpdateAndBlankValuesAreRefused() throws Exception {
        UUID id = app.createUser("strict", "USER", false);

        List<List<String>> cases = List.of(
                List.of("{}", "nothing to update"),
                List.of("{\"username\":\" \"}", "username cannot be blank"),
                List.of("{\"fullName\":\" \"}", "fullName cannot be blank"),
                // Refused by the request's own rules, before the service sees it.
                List.of("{\"email\":\"\"}", "email must look like name@example.com"),
                List.of("{\"role\":\"BOSS\"}", "role must be USER, ADMIN or SYS_ADMIN"),
                // With two mistakes, the username is reported first.
                List.of("{\"username\":\" \",\"role\":\"BOSS\"}", "username cannot be blank"),
                // An unknown application is reported before anything else.
                List.of(
                        "{\"username\":\" \",\"assignedApplicationIds\":[999999]}",
                        "assignedApplicationIds contains an unknown application"));
        for (List<String> bad : cases) {
            HttpResponse<String> response = app.send("PUT", USERS + "/" + id, sysAdmin, bad.get(0));
            assertThat(response.statusCode()).as(bad.get(0)).isEqualTo(400);
            assertThat(response.body()).as(bad.get(0)).contains(bad.get(1));
        }
    }

    @Test
    void becomingAnAdminRemovesAssignmentsAndAuditsTheRole() throws Exception {
        UUID id = idOf(create(sysAdmin, USERS, newUser("promoted", "USER", "[" + firstApp + "]")));

        app.send("PUT", USERS + "/" + id, sysAdmin, "{\"role\":\"ADMIN\"}");

        assertThat(assignments("promoted")).isEmpty();
        assertAudit(
                audit(id).get(1),
                "UPDATE_USER|admin|SYS_ADMIN|SUCCESS",
                "{\"oldRole\":\"USER\",\"newRole\":\"ADMIN\"}");
    }

    @Test
    void theLastSysAdminCannotBeDemoted() throws Exception {
        UUID id = idOf(listed("admin"));

        HttpResponse<String> response = app.send("PUT", USERS + "/" + id, sysAdmin, "{\"role\":\"ADMIN\"}");

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("\"code\":\"LAST_SYS_ADMIN\"");
    }

    @Test
    void nobodyDeletesThemselves() throws Exception {
        HttpResponse<String> response = app.send("DELETE", USERS + "/" + idOf(listed("admin")), sysAdmin, null);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("\"code\":\"SELF_DELETE_FORBIDDEN\"");
    }

    @Test
    void deletingEndsTheSessionAndIsAudited() throws Exception {
        UUID id = app.createUser("leaving", "USER", false);
        String cookie = app.login("leaving");

        HttpResponse<String> response = app.send("DELETE", USERS + "/" + id, sysAdmin, null);

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(listed("leaving")).isNull();
        assertThat(app.send("GET", "/api/v1/applications", cookie, null).statusCode())
                .isEqualTo(401);
        assertAudit(
                audit(id).getLast(),
                "DELETE_USER|admin|SYS_ADMIN|SUCCESS",
                "{\"username\":\"leaving\",\"role\":\"USER\"}");
    }

    @Test
    void resettingEndsTheSessionAndIsAuditedWithoutThePassword() throws Exception {
        UUID id = app.createUser("forgetful", "USER", false);
        String cookie = app.login("forgetful");

        HttpResponse<String> response = app.send("POST", USERS + "/" + id + "/reset-password", sysAdmin, null);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.properties()).hasSize(1);
        assertThat(body.get("temporaryPassword").asText()).matches("[A-Za-z0-9_-]{32}");
        assertThat(app.send("GET", "/api/v1/applications", cookie, null).statusCode())
                .isEqualTo(401);
        assertThat(listed("forgetful").get("must_change_password").asBoolean()).isTrue();
        assertAudit(audit(id).getLast(), "RESET_PASSWORD|admin|SYS_ADMIN|SUCCESS", "{\"username\":\"forgetful\"}");
    }
}
