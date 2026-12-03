package com.watchtower.admin.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.watchtower.admin.application.ApplicationRepository;
import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.common.Role;
import com.watchtower.admin.security.AccessGuard;
import com.watchtower.admin.security.Action;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** A maintenance change is saved before it is audited, so a failing audit write must not fail it. */
class MaintenanceAuditFailureTest {

    private final AccessGuard guard = mock(AccessGuard.class);
    private final AuditWriter audit = mock(AuditWriter.class);
    private final MaintenanceService service = mock(MaintenanceService.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final MaintenanceController controller = new MaintenanceController(guard, audit, service, applications);

    @BeforeEach
    void setUp() {
        when(guard.requireApplication(Action.CONTROL_APPLICATION, 1L))
                .thenReturn(new AccessGuard.Caller(UUID.randomUUID(), "alice", Role.ADMIN));
        when(applications.findNameById(1L)).thenReturn(Optional.of("Orders"));
        doThrow(new IllegalStateException("database busy"))
                .when(audit)
                .write(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void schedulingStillSucceeds() {
        Instant startsAt = Instant.now().plus(Duration.ofHours(1));
        var request = new MaintenanceController.StartRequest(startsAt, startsAt.plus(Duration.ofHours(1)), null);

        var response = controller.start(1L, request, new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        verify(service).start(anyLong(), any(), any(), any(), any());
    }

    @Test
    void endingStillSucceeds() {
        when(service.end(1L)).thenReturn(true);

        var response = controller.end(1L, new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(204);
    }
}
