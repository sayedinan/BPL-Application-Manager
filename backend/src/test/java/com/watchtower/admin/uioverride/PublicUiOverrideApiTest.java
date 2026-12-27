package com.watchtower.admin.uioverride;

import static org.assertj.core.api.Assertions.assertThat;

import com.watchtower.admin.support.TestApp;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

/** The overrides the sign-in and password pages read without a session. */
class PublicUiOverrideApiTest {

    private static final String URL = "/api/v1/public/ui-overrides";
    private static final String INSERT = "INSERT INTO ui_override (key, value) VALUES (?, ?)";
    private static final String BOTH_LISTED = "{\"signIn.title\":\"Welcome\",\"theme.toDark\":\"Dark\"}";

    @TempDir
    static Path dir;

    private static TestApp app;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void start() {
        app = new TestApp(dir);
        jdbc = app.ctx.getBean(JdbcTemplate.class);
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    @BeforeEach
    void clear() {
        jdbc.update("DELETE FROM ui_override");
    }

    private static void insertListedAndUnlisted() {
        jdbc.update(INSERT, "signIn.title", "Welcome");
        jdbc.update(INSERT, "theme.toDark", "Dark");
        jdbc.update(INSERT, "menu.users", "People");
        jdbc.update(INSERT, "maintenance.title", "Planned work");
        jdbc.update(INSERT, "signIn.other", "Unknown");
    }

    private static HttpResponse<String> get(String path, String cookie) throws Exception {
        return app.send("GET", path, cookie, null);
    }

    @Test
    void answersOnlyListedKeys() throws Exception {
        assertThat(get(URL, null).body()).isEqualTo("{}");

        insertListedAndUnlisted();
        HttpResponse<String> response = get(URL, null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(BOTH_LISTED);

        jdbc.update("DELETE FROM ui_override WHERE key IN ('menu.users', 'maintenance.title', 'signIn.other')");
        assertThat(get(URL, null).body()).isEqualTo(BOTH_LISTED);
    }

    @Test
    void ignoresInput() throws Exception {
        insertListedAndUnlisted();

        assertThat(get(URL + "?key=menu.users&keys=menu.users", null).body()).isEqualTo(BOTH_LISTED);
    }

    @Test
    void givesASignedInAccountNoMore() throws Exception {
        insertListedAndUnlisted();
        app.createUser("plain", "USER", false);

        assertThat(get(URL, app.login("plain")).body()).isEqualTo(BOTH_LISTED);
    }

    @Test
    void staysOpenDuringAForcedPasswordChange() throws Exception {
        app.createUser("forced", "USER", true);
        String cookie = app.login("forced");

        assertThat(get(URL, cookie).statusCode()).isEqualTo(200);
        assertThat(get("/api/v1/ui-overrides", cookie).statusCode()).isEqualTo(403);
    }

    @Test
    void opensNothingElse() throws Exception {
        for (String method : List.of("HEAD", "POST", "PUT", "DELETE")) {
            assertThat(app.send(method, URL, null, null).statusCode())
                    .as(method)
                    .isEqualTo(401);
        }
        for (String path : List.of("/api/v1/public/other", URL + "/x")) {
            assertThat(get(path, null).statusCode()).as(path).isEqualTo(401);
        }
    }

    @Test
    void createsNoSession() throws Exception {
        String count = "SELECT COUNT(*) FROM SPRING_SESSION";
        Integer before = jdbc.queryForObject(count, Integer.class);

        HttpResponse<String> anonymous = get(URL, null);

        assertThat(anonymous.statusCode()).isEqualTo(200);
        assertThat(anonymous.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(jdbc.queryForObject(count, Integer.class)).isEqualTo(before);
        assertThat(get(URL, "SESSION=bWFkZS11cA==").statusCode()).isEqualTo(200);
    }

    @Test
    void isNotCached() throws Exception {
        assertThat(get(URL, null).headers().firstValue("Cache-Control").orElseThrow())
                .contains("no-store");
    }

    @Test
    void isUnderTheAddressRateLimit(@TempDir Path limitedDir) throws Exception {
        try (TestApp limited = new TestApp(limitedDir, "--rate-limit.api-per-ip-per-minute=2")) {
            assertThat(limited.send("GET", URL, null, null).statusCode()).isEqualTo(200);
            assertThat(limited.send("GET", URL, null, null).statusCode()).isEqualTo(200);
            assertThat(limited.send("GET", URL, null, null).statusCode()).isEqualTo(429);
        }
    }

    /**
     * Fails when a page gains a text key that is not public, and when a public key is on no page. Gradle
     * does not see frontend changes, so use {@code --rerun} after one.
     */
    @Test
    void listsExactlyTheKeysThePagesUse() throws IOException {
        Path src = Path.of("..", "frontend", "src");
        List<Path> files;
        try (Stream<Path> pages = Files.list(src.resolve("auth"))) {
            files = pages.filter(
                            p -> p.toString().endsWith(".tsx") && !p.toString().endsWith(".test.tsx"))
                    .toList();
        }

        StringBuilder sources = new StringBuilder();
        Set<String> shared = new LinkedHashSet<>();
        for (Path file : files) {
            String source = Files.readString(file);
            sources.append(source);
            Matcher imported = Pattern.compile("'@/components/ui/(\\w+)'").matcher(source);
            while (imported.find()) shared.add(imported.group(1));
        }
        for (String component : shared) {
            sources.append(Files.readString(src.resolve("components/ui/" + component + ".tsx")));
        }

        List<String> used = Pattern.compile("(?m)^  '([A-Za-z0-9.]+)':")
                .matcher(Files.readString(src.resolve("lib/uiText.ts")))
                .results()
                .map(key -> key.group(1))
                .filter(key -> sources.indexOf("'" + key + "'") >= 0)
                .toList();

        assertThat(UiOverrideController.PUBLIC_KEYS).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(used);
    }
}
