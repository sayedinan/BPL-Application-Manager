package com.bpl.orderapp.admin.maintenance;

import com.bpl.orderapp.admin.application.ApplicationRepository;
import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.common.NotFoundException;
import com.bpl.orderapp.admin.security.AccessGuard;
import com.bpl.orderapp.admin.security.Action;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Maintenance windows for one application. While a window is open, alerts about changes made outside
 * the dashboard are held back (see {@link MaintenanceService}). Anyone who may start and stop the
 * application may set its window.
 */
@RestController
@RequestMapping("/api/v1/applications/{id}/maintenance")
public class MaintenanceController {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceController.class);

    private final AccessGuard accessGuard;
    private final AuditWriter auditWriter;
    private final MaintenanceService maintenanceService;
    private final ApplicationRepository applicationRepository;

    public MaintenanceController(
            AccessGuard accessGuard,
            AuditWriter auditWriter,
            MaintenanceService maintenanceService,
            ApplicationRepository applicationRepository) {
        this.accessGuard = accessGuard;
        this.auditWriter = auditWriter;
        this.maintenanceService = maintenanceService;
        this.applicationRepository = applicationRepository;
    }

    /** The request body of PUT. The rules for these values are in {@link MaintenanceWindowRules}. */
    public record StartRequest(Instant startsAt, Instant endsAt, String note) {}

    /** Schedules a window, or replaces the application's existing one. */
    @PutMapping
    public ResponseEntity<MaintenanceWindowResponse> start(
            @PathVariable Long id, @RequestBody StartRequest request, HttpServletRequest httpRequest) {
        AccessGuard.Caller caller = accessGuard.requireApplication(Action.CONTROL_APPLICATION, id);
        // Looked up before the window is checked: a missing application answers 404, not 400.
        String appName = applicationName(id);
        MaintenanceWindow window =
                MaintenanceWindowRules.resolve(request.startsAt(), request.endsAt(), request.note(), Instant.now());
        maintenanceService.start(id, window.startsAt(), window.endsAt(), window.note(), caller.username());
        audit(caller, id, appName, startedDetail(window), httpRequest);
        return ResponseEntity.ok(MaintenanceWindowResponse.from(window));
    }

    /** Ends or cancels the window. Answers 204 even if there was none, and audits only a real change. */
    @DeleteMapping
    public ResponseEntity<Void> end(@PathVariable Long id, HttpServletRequest httpRequest) {
        AccessGuard.Caller caller = accessGuard.requireApplication(Action.CONTROL_APPLICATION, id);
        String appName = applicationName(id);
        if (maintenanceService.end(id)) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("change", "maintenance_ended");
            audit(caller, id, appName, detail, httpRequest);
        }
        return ResponseEntity.noContent().build();
    }

    private static Map<String, Object> startedDetail(MaintenanceWindow window) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("change", "maintenance_started");
        detail.put("startsAt", window.startsAt().toString());
        detail.put("endsAt", window.endsAt().toString());
        if (window.note() != null) {
            detail.put("note", window.note());
        }
        return detail;
    }

    private String applicationName(Long applicationId) {
        return applicationRepository.findNameById(applicationId).orElseThrow(NotFoundException::new);
    }

    // The change is already saved, so a failed audit write is logged and does not fail the request.
    private void audit(
            AccessGuard.Caller caller,
            Long applicationId,
            String appName,
            Map<String, Object> detail,
            HttpServletRequest httpRequest) {
        try {
            auditWriter.write(
                    "UPDATE_APPLICATION",
                    caller.username(),
                    caller.role().name(),
                    applicationId,
                    appName,
                    null,
                    detail,
                    "SUCCESS",
                    httpRequest);
        } catch (Exception e) {
            log.warn("Audit write failed for maintenance change (application id={})", applicationId, e);
        }
    }
}
