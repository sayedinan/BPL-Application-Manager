package com.bpl.orderapp.admin.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bpl.orderapp.admin.health.HealthReadService;
import com.bpl.orderapp.admin.status.StatusPollingOrchestrator;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MaintenanceServiceTest {

    private final ApplicationMaintenanceRepository windows = mock(ApplicationMaintenanceRepository.class);
    private final StatusPollingOrchestrator statusPolling = mock(StatusPollingOrchestrator.class);
    private final HealthReadService healthReads = mock(HealthReadService.class);
    private final MaintenanceService service = new MaintenanceService(windows, statusPolling, healthReads);

    private void storedWindowStarting(Duration fromNow) {
        ApplicationMaintenance window = new ApplicationMaintenance(1L);
        Instant startsAt = Instant.now().plus(fromNow);
        window.schedule(startsAt, startsAt.plus(Duration.ofHours(1)), null, "admin");
        when(windows.findById(1L)).thenReturn(Optional.of(window));
    }

    @Test
    void endingAnOpenWindowSendsTheHeldBackAlertAndRefreshesTheScreen() {
        storedWindowStarting(Duration.ofMinutes(-10));
        when(windows.deleteWindow(1L)).thenReturn(1);

        assertThat(service.end(1L)).isTrue();

        verify(statusPolling).notifyIfStillOffline(1L);
        verify(healthReads).publish(1L);
    }

    @Test
    void endingAWindowThatHasNotStartedOnlyRefreshesTheScreen() {
        storedWindowStarting(Duration.ofHours(1));
        when(windows.deleteWindow(1L)).thenReturn(1);

        assertThat(service.end(1L)).isTrue();

        verify(statusPolling, never()).notifyIfStillOffline(1L);
        verify(healthReads).publish(1L);
    }

    @Test
    void losingTheRaceToCloseAWindowDoesNothingMore() {
        storedWindowStarting(Duration.ofMinutes(-10));
        when(windows.deleteWindow(1L)).thenReturn(0);

        assertThat(service.end(1L)).isFalse();

        verify(statusPolling, never()).notifyIfStillOffline(1L);
        verify(healthReads, never()).publish(1L);
    }

    @Test
    void anExpiredWindowIsClosedAndFollowedUpEvenIfTheAlertFails() {
        when(windows.findExpiredApplicationIds(any())).thenReturn(List.of(1L));
        when(windows.deleteWindowIfEnded(org.mockito.ArgumentMatchers.eq(1L), any()))
                .thenReturn(1);
        org.mockito.Mockito.doThrow(new IllegalStateException("mail down"))
                .when(statusPolling)
                .notifyIfStillOffline(1L);

        service.closeExpiredWindows();

        verify(healthReads).publish(1L);
    }

    @Test
    void aDatabaseFailureDoesNotEscapeTheScheduledJob() {
        when(windows.findExpiredApplicationIds(any())).thenThrow(new IllegalStateException("database busy"));

        assertThatCode(service::closeExpiredWindows).doesNotThrowAnyException();
    }
}
