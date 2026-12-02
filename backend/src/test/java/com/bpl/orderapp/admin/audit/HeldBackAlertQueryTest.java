package com.bpl.orderapp.admin.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.bpl.orderapp.admin.support.TestApp;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** "Was this application's offline alert held back during a maintenance window?", against a real database. */
class HeldBackAlertQueryTest {

    @TempDir
    static Path dir;

    private static TestApp app;
    private static AuditWriter writer;
    private static AuditLogReader reader;

    @BeforeAll
    static void start() {
        app = new TestApp(dir);
        writer = app.ctx.getBean(AuditWriter.class);
        reader = app.ctx.getBean(AuditLogReader.class);
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    private static void write(String action, Long applicationId, Map<String, Object> detail) {
        write(action, applicationId, detail, "SUCCESS");
    }

    private static void write(String action, Long applicationId, Map<String, Object> detail, String result) {
        writer.write(action, "system", "SYSTEM", applicationId, "App " + applicationId, null, detail, result, null);
    }

    private static final Map<String, Object> HELD_BACK = Map.of("source", "EXTERNAL", "maintenance", true);
    private static final Map<String, Object> NOT_HELD_BACK = Map.of("source", "EXTERNAL");

    @Test
    void anOfflineChangeDuringMaintenanceCounts() throws Exception {
        Instant before = Instant.now().minusSeconds(5);
        write("APPLICATION_OFFLINE", 101L, HELD_BACK);

        assertThat(reader.offlineAlertWasHeldBack(101L, before)).isTrue();
    }

    @Test
    void anOfflineChangeOutsideMaintenanceDoesNot() {
        Instant before = Instant.now().minusSeconds(5);
        write("APPLICATION_OFFLINE", 102L, NOT_HELD_BACK);

        assertThat(reader.offlineAlertWasHeldBack(102L, before)).isFalse();
    }

    @Test
    void anOlderEntryDoesNot() throws Exception {
        write("APPLICATION_OFFLINE", 103L, HELD_BACK);
        Thread.sleep(20);

        assertThat(reader.offlineAlertWasHeldBack(103L, Instant.now())).isFalse();
    }

    @Test
    void anotherApplicationDoesNot() {
        Instant before = Instant.now().minusSeconds(5);
        write("APPLICATION_OFFLINE", 104L, HELD_BACK);

        assertThat(reader.offlineAlertWasHeldBack(105L, before)).isFalse();
    }

    @Test
    void lastStartedAtIgnoresAStartThatFailed() {
        write("START_APPLICATION", 201L, Map.of(), "SUCCESS");
        Instant good = reader.lastStartedAt(201L).orElseThrow();
        write("START_APPLICATION", 201L, Map.of("reason", "timeout"), "FAILURE");

        assertThat(reader.lastStartedAt(201L)).contains(good);
    }

    @Test
    void lastStartedAtIsEmptyWhenEveryStartFailed() {
        write("START_APPLICATION", 202L, Map.of("reason", "timeout"), "FAILURE");

        assertThat(reader.lastStartedAt(202L)).isEmpty();
    }

    @Test
    void anOnlineChangeDoesNot() {
        Instant before = Instant.now().minusSeconds(5);
        write("APPLICATION_ONLINE", 106L, HELD_BACK);

        assertThat(reader.offlineAlertWasHeldBack(106L, before)).isFalse();
    }

    @Test
    void aStopFromTheDashboardDuringMaintenanceDoesNot() {
        Instant before = Instant.now().minusSeconds(5);
        write("STOP_APPLICATION", 107L, Map.of());

        assertThat(reader.offlineAlertWasHeldBack(107L, before)).isFalse();
    }
}
