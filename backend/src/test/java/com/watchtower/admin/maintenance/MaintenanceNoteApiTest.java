package com.watchtower.admin.maintenance;

import static org.assertj.core.api.Assertions.assertThat;

import com.watchtower.admin.support.TestApp;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

/** The suggested maintenance notes, edited with SQL while the application runs. */
class MaintenanceNoteApiTest {

    private static final String URL = "/api/v1/maintenance-notes";

    @TempDir
    static Path dir;

    @Test
    void needsSignInAndShowsDatabaseChangesWithoutARestart() throws Exception {
        TestApp app = new TestApp(dir);
        try {
            String admin = app.login("admin");
            assertThat(app.send("GET", URL, null, null).statusCode()).isEqualTo(401);
            assertThat(app.send("GET", URL, admin, null).body()).isEqualTo("[\"Monthly update\",\"Security patch\"]");

            JdbcTemplate jdbc = app.ctx.getBean(JdbcTemplate.class);
            jdbc.update("INSERT INTO maintenance_note_option (note) VALUES ('Server restart')");
            jdbc.update("DELETE FROM maintenance_note_option WHERE note = 'Security patch'");

            assertThat(app.send("GET", URL, admin, null).body()).isEqualTo("[\"Monthly update\",\"Server restart\"]");
        } finally {
            app.close();
        }
    }
}
