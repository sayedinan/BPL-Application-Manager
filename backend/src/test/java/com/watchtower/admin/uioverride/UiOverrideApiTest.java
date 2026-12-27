package com.watchtower.admin.uioverride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.watchtower.admin.support.TestApp;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Text and icon overrides, edited with SQL while the application runs. */
class UiOverrideApiTest {

    private static final String URL = "/api/v1/ui-overrides";
    private static final String INSERT = "INSERT INTO ui_override (key, value) VALUES (?, ?)";

    @TempDir
    static Path dir;

    private static TestApp app;
    private static JdbcTemplate jdbc;
    private static String admin;

    @BeforeAll
    static void start() throws Exception {
        app = new TestApp(dir);
        jdbc = app.ctx.getBean(JdbcTemplate.class);
        admin = app.login("admin");
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    @BeforeEach
    void clear() {
        jdbc.update("DELETE FROM ui_override");
    }

    private static String overrides() throws Exception {
        return app.send("GET", URL, admin, null).body();
    }

    @Test
    void needsSignIn() throws Exception {
        assertThat(app.send("GET", URL, null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void showsEachDatabaseChangeWithoutARestart() throws Exception {
        assertThat(overrides()).isEqualTo("{}");

        jdbc.update(INSERT, "maintenance.title", "Planned work");
        assertThat(overrides()).isEqualTo("{\"maintenance.title\":\"Planned work\"}");

        // The add-or-change statement from DB-OPERATIONS.md.
        jdbc.update(INSERT + " ON CONFLICT(key) DO UPDATE SET value = excluded.value", "maintenance.title", "Upkeep");
        assertThat(overrides()).isEqualTo("{\"maintenance.title\":\"Upkeep\"}");

        jdbc.update("DELETE FROM ui_override WHERE key = ?", "maintenance.title");
        assertThat(overrides()).isEqualTo("{}");
    }

    @Test
    void theTableRefusesInvalidRows() {
        assertRefused("maintenance.title", "   ");
        assertRefused("maintenance.title", "x".repeat(501));
        assertRefused("", "text");
        assertRefused("k".repeat(101), "text");
        assertRefused("maintenance/title", "text");
    }

    private static void assertRefused(String key, String value) {
        assertThatThrownBy(() -> jdbc.update(INSERT, key, value))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("CHECK constraint failed");
    }
}
