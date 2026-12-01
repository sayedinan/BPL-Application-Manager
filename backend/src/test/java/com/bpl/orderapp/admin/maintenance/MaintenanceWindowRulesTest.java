package com.bpl.orderapp.admin.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class MaintenanceWindowRulesTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant START = NOW.plus(Duration.ofHours(1));
    private static final String DURATION =
            "The window must last between 5 minutes and 24 hours, and end after it starts";

    private static MaintenanceWindow resolve(Instant startsAt, Instant endsAt, String note) {
        return MaintenanceWindowRules.resolve(startsAt, endsAt, note, NOW);
    }

    private static void assertRefused(Instant startsAt, Instant endsAt, String note, String message) {
        assertThatThrownBy(() -> resolve(startsAt, endsAt, note))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode().value()).isEqualTo(400);
                    assertThat(refused.getReason()).isEqualTo(message);
                });
    }

    @Test
    void aWindowMayLastFromFiveMinutesToTwentyFourHours() {
        assertThat(resolve(START, START.plus(Duration.ofMinutes(5)), null).endsAt())
                .isEqualTo(START.plus(Duration.ofMinutes(5)));
        assertThat(resolve(START, START.plus(Duration.ofHours(24)), null).startsAt())
                .isEqualTo(START);
        assertRefused(START, START.plus(Duration.ofMinutes(5)).minusSeconds(1), null, DURATION);
        assertRefused(START, START.plus(Duration.ofMinutes(1441)), null, DURATION);
        assertRefused(START, START, null, DURATION);
    }

    @Test
    void noStartMeansNow() {
        assertThat(resolve(null, NOW.plus(Duration.ofHours(1)), null).startsAt())
                .isEqualTo(NOW);
    }

    @Test
    void aStartUpToFiveMinutesAgoBecomesNowAndAnOlderOneIsRefused() {
        Instant end = NOW.plus(Duration.ofHours(1));

        assertThat(resolve(NOW.minus(Duration.ofMinutes(5)), end, null).startsAt())
                .isEqualTo(NOW);
        assertRefused(NOW.minus(Duration.ofMinutes(5)).minusSeconds(1), end, null, "startsAt must not be in the past");
    }

    @Test
    void aWindowMayStartAtMostThirtyDaysAhead() {
        Instant limit = NOW.plus(Duration.ofDays(30));

        assertThat(resolve(limit, limit.plus(Duration.ofHours(1)), null).startsAt())
                .isEqualTo(limit);
        assertRefused(limit.plusSeconds(1), limit.plus(Duration.ofHours(2)), null, "startsAt must be within 30 days");
    }

    @Test
    void theEndIsRequired() {
        assertRefused(START, null, null, "endsAt is required");
    }

    @Test
    void theNoteIsTrimmedAndABlankNoteIsDropped() {
        Instant end = START.plus(Duration.ofHours(1));

        assertThat(resolve(START, end, "  patching  ").note()).isEqualTo("patching");
        assertThat(resolve(START, end, "   ").note()).isNull();
        assertThat(resolve(START, end, null).note()).isNull();
        assertThat(resolve(START, end, "x".repeat(200)).note()).hasSize(200);
        assertRefused(START, end, "x".repeat(201), "note must be at most 200 characters");
        assertRefused(START, end, "a\tb", "note must not contain control characters or line breaks");
    }

    @Test
    void aBadTimeIsReportedBeforeABadNote() {
        assertRefused(START, START, "x".repeat(201), DURATION);
    }
}
