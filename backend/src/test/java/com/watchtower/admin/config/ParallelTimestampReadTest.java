package com.watchtower.admin.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.watchtower.admin.maintenance.ApplicationMaintenance;
import com.watchtower.admin.maintenance.ApplicationMaintenanceRepository;
import com.watchtower.admin.support.TestApp;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

/** Instants read through JPA must be the stored ones, also while other threads are reading. */
class ParallelTimestampReadTest {

    // Below the test pool size, so that no reader waits for a connection.
    private static final int THREADS = 4;
    private static final int READS_PER_THREAD = 500;

    @TempDir
    Path dir;

    @Test
    void parallelReadsReturnEachRowsOwnTimes() throws Exception {
        try (TestApp app = new TestApp(dir)) {
            JdbcTemplate jdbc = app.ctx.getBean(JdbcTemplate.class);
            ApplicationMaintenanceRepository windows = app.ctx.getBean(ApplicationMaintenanceRepository.class);
            List<Long> ids = new ArrayList<>();
            List<List<Instant>> expected = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                long id = app.createApplication("app-" + i);
                // Years apart, and in the future so that the scheduled cleanup leaves them alone.
                Instant base = Instant.parse((2040 + 10 * i) + "-06-15T12:00:00Z");
                List<Instant> times = List.of(base, base.plusSeconds(3600), base.plusSeconds(7200));
                jdbc.update(
                        "insert into application_maintenance"
                                + " (application_id, starts_at, ends_at, started_by, started_at)"
                                + " values (?, ?, ?, 'test', ?)",
                        id,
                        times.get(0).toEpochMilli(),
                        times.get(1).toEpochMilli(),
                        times.get(2).toEpochMilli());
                ids.add(id);
                expected.add(times);
            }

            AtomicInteger wrong = new AtomicInteger();
            AtomicInteger failed = new AtomicInteger();
            List<Callable<Void>> readers = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                long id = ids.get(i);
                List<Instant> own = expected.get(i);
                readers.add(() -> {
                    for (int n = 0; n < READS_PER_THREAD; n++) {
                        try {
                            // As the UI reads it. Unlike findById there is no transaction, which would take the
                            // write lock (transaction_mode=IMMEDIATE) and so let only one thread read at a time.
                            ApplicationMaintenance w = windows.findByApplicationIdAndEndsAtAfter(id, Instant.EPOCH)
                                    .orElseThrow();
                            if (!own.equals(List.of(w.getStartsAt(), w.getEndsAt(), w.getStartedAt()))) {
                                wrong.incrementAndGet();
                            }
                        } catch (RuntimeException e) {
                            // A Calendar changed by two threads at once can also throw.
                            failed.incrementAndGet();
                        }
                    }
                    return null;
                });
            }
            ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            try {
                for (Future<Void> result : pool.invokeAll(readers)) {
                    result.get();
                }
            } finally {
                pool.shutdownNow();
            }
            assertEquals(
                    "wrong=0 failed=0",
                    "wrong=" + wrong + " failed=" + failed,
                    "of " + THREADS * READS_PER_THREAD + " reads");
        }
    }

    @Test
    void storedValueIsEpochMillisecondsAndReadsBackUnchanged() throws Exception {
        TimeZone before = TimeZone.getDefault();
        // 01:30 on this day does not exist as London wall-clock time.
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"));
        try (TestApp app = new TestApp(dir)) {
            JdbcTemplate jdbc = app.ctx.getBean(JdbcTemplate.class);
            ApplicationMaintenanceRepository windows = app.ctx.getBean(ApplicationMaintenanceRepository.class);
            long id = app.createApplication("app");
            Instant inGap = Instant.parse("2037-03-29T01:30:00Z");
            Instant subMillisecond = Instant.parse("2040-01-01T00:00:00.123456789Z");

            ApplicationMaintenance window = new ApplicationMaintenance(id);
            window.schedule(inGap, subMillisecond, null, "test");
            windows.save(window);

            Map<String, Object> row = jdbc.queryForMap(
                    "select starts_at, ends_at, typeof(starts_at) as starts_type, typeof(ends_at) as ends_type"
                            + " from application_maintenance where application_id = ?",
                    id);
            assertEquals("integer", row.get("starts_type"));
            assertEquals("integer", row.get("ends_type"));
            assertEquals(inGap.toEpochMilli(), ((Number) row.get("starts_at")).longValue());
            assertEquals(subMillisecond.toEpochMilli(), ((Number) row.get("ends_at")).longValue());
            ApplicationMaintenance read = windows.findById(id).orElseThrow();
            assertEquals(inGap, read.getStartsAt());
            assertEquals(subMillisecond.truncatedTo(ChronoUnit.MILLIS), read.getEndsAt());
        } finally {
            TimeZone.setDefault(before);
        }
    }
}
