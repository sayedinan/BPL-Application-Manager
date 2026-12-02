package com.bpl.orderapp.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.bpl.orderapp.admin.support.TestApp;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What a monitor sees at /actuator/health when the optional mail account is not set up. */
class ActuatorHealthTest {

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

    @Test
    void missingMailSettingsDoNotMakeTheAppLookDown() throws Exception {
        HttpResponse<String> response = app.send("GET", "/actuator/health", null, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
    }
}
