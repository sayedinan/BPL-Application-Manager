package com.bpl.orderapp.admin.status;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class FlapDetectorTest {

    private static final Instant START = Instant.parse("2026-12-01T10:00:00Z");

    private final FlapDetector detector = new FlapDetector();

    private FlapDetector.Verdict at(long application, long seconds) {
        return detector.record(application, START.plusSeconds(seconds));
    }

    @Test
    void theThirdChangeInTwoMinutesIsSilenced() {
        assertThat(at(1, 0).alert()).isTrue();
        assertThat(at(1, 60).alert()).isTrue();
        assertThat(at(1, 120).alert()).isFalse();
    }

    @Test
    void aChangeJustOutsideTheWindowNoLongerCounts() {
        at(1, 0);
        at(1, 60);

        assertThat(at(1, 121).alert()).isTrue();
    }

    @Test
    void eachApplicationIsCountedOnItsOwn() {
        at(1, 0);
        at(1, 1);

        assertThat(at(2, 2).alert()).isTrue();
    }

    @Test
    void afterSixtyQuietSecondsTheNextAlertSaysItHadBeenFlappingOnce() {
        at(1, 0);
        at(1, 10);
        at(1, 100);
        assertThat(at(1, 135).alert()).isFalse(); // 35 seconds after the last change

        FlapDetector.Verdict settled = at(1, 400);

        assertThat(settled.alert()).isTrue();
        assertThat(settled.note()).startsWith("(This application was flapping");
        assertThat(at(1, 900).note()).isNull();
    }

    /** The maintenance thread and a health-check thread can count changes of one application together. */
    @Test
    void countingFromSeveralThreadsAtOnceDoesNotBreak() throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            java.util.List<java.util.concurrent.Future<?>> jobs = new java.util.ArrayList<>();
            for (int thread = 0; thread < 8; thread++) {
                jobs.add(pool.submit(() -> {
                    for (int i = 0; i < 20_000; i++) {
                        detector.record(1L, START.plusSeconds(i % 60));
                    }
                }));
            }
            for (java.util.concurrent.Future<?> job : jobs) {
                job.get(); // rethrows anything a thread threw
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anOrdinaryAlertHasNoNote() {
        assertThat(at(1, 0).note()).isNull();
    }
}
