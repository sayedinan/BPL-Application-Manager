package com.bpl.orderapp.admin.status;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class DashboardActionsTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final DashboardActions actions = new DashboardActions();

    private DashboardActions.Cause causeOfBecoming(boolean online, Instant at) {
        return actions.explain(1L, online, at);
    }

    @Test
    void withNothingExpectedAChangeCameFromOutside() {
        assertThat(causeOfBecoming(true, NOW).source()).isEqualTo(DashboardActions.Source.OUTSIDE);
    }

    @Test
    void theExpectedStateIsCausedByTheDashboard() {
        actions.expect(1L, "alice", "ADMIN", true);

        assertThat(causeOfBecoming(true, NOW).source()).isEqualTo(DashboardActions.Source.DASHBOARD);
        assertThat(causeOfBecoming(false, NOW).source()).isEqualTo(DashboardActions.Source.OUTSIDE);
    }

    @Test
    void aLateResultNamesWhoAskedAndIsUsedOnce() {
        actions.expect(1L, "alice", "ADMIN", false);
        actions.awaitLateResult(1L, NOW);

        DashboardActions.Cause cause = causeOfBecoming(false, NOW.plus(Duration.ofMinutes(5)));

        assertThat(cause.source()).isEqualTo(DashboardActions.Source.DASHBOARD_DELAYED);
        assertThat(cause.requestedBy()).isEqualTo("alice");
        assertThat(causeOfBecoming(false, NOW).source()).isEqualTo(DashboardActions.Source.OUTSIDE);
    }

    @Test
    void afterFiveMinutesTheRequestIsForgotten() {
        actions.expect(1L, "alice", "ADMIN", true);
        actions.awaitLateResult(1L, NOW);

        Instant tooLate = NOW.plus(Duration.ofMinutes(5)).plusMillis(1);

        assertThat(causeOfBecoming(true, tooLate).source()).isEqualTo(DashboardActions.Source.OUTSIDE);
    }

    @Test
    void waitingForALateResultWithoutARequestDoesNothing() {
        actions.awaitLateResult(1L, NOW);

        assertThat(causeOfBecoming(true, NOW).source()).isEqualTo(DashboardActions.Source.OUTSIDE);
    }

    @Test
    void aClearedRequestIsForgotten() {
        actions.expect(1L, "alice", "ADMIN", true);
        actions.clear(1L);

        assertThat(causeOfBecoming(true, NOW).source()).isEqualTo(DashboardActions.Source.OUTSIDE);
    }
}
