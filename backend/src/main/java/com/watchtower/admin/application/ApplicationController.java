package com.watchtower.admin.application;

import com.watchtower.admin.common.ErrorCode;
import com.watchtower.admin.common.InvalidCredentialsException;
import com.watchtower.admin.common.NotFoundException;
import com.watchtower.admin.log.ApplicationLogLineRepository;
import com.watchtower.admin.security.AccessGuard;
import com.watchtower.admin.security.Action;
import com.watchtower.admin.status.StatusPollingOrchestrator;
import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

/**
 * The application endpoints: list, details, statistics, log lines, create, edit, delete, start, stop and
 * the connection test. The work is in {@link ApplicationService} and {@link StartStopFlow}; this class
 * checks access, keeps actions on one application from overlapping, and shapes the responses.
 *
 * <p>This class never sets whether an application is online. Only the health check does, through
 * {@link StatusPollingOrchestrator}.
 */
@RestController
@RequestMapping("/api/v1/applications")
public class ApplicationController {

    private final ApplicationService applications;
    private final StartStopFlow startStop;
    private final ApplicationStatistics statistics;
    private final AccessGuard accessGuard;
    private final StatusPollingOrchestrator statusPolling;
    private final ApplicationRepository applicationRepository;
    private final UserRepository userRepository;
    private final ApplicationLogLineRepository logLineRepository;

    private final Set<Long> busy = ConcurrentHashMap.newKeySet();

    ApplicationController(
            ApplicationService applications,
            StartStopFlow startStop,
            ApplicationStatistics statistics,
            AccessGuard accessGuard,
            StatusPollingOrchestrator statusPolling,
            ApplicationRepository applicationRepository,
            UserRepository userRepository,
            ApplicationLogLineRepository logLineRepository) {
        this.applications = applications;
        this.startStop = startStop;
        this.statistics = statistics;
        this.accessGuard = accessGuard;
        this.statusPolling = statusPolling;
        this.applicationRepository = applicationRepository;
        this.userRepository = userRepository;
        this.logLineRepository = logLineRepository;
    }

    @GetMapping
    public ResponseEntity<List<ApplicationResponses.Summary>> list() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal())) {
            throw new InvalidCredentialsException();
        }
        String username = auth.getPrincipal().toString();
        User user = userRepository.findByUsername(username).orElseThrow(InvalidCredentialsException::new);
        String role = user.getRole();

        // A just-created application may not have a streak row yet (its first
        // status check hasn't landed); the repository returns null online for
        // it, which reads as offline here.
        List<ApplicationListRow> rows = ("SYS_ADMIN".equals(role) || "ADMIN".equals(role))
                ? applicationRepository.findAllWithStatus()
                : applicationRepository.findAssignedWithStatus(user.getId());
        return ResponseEntity.ok(
                rows.stream().map(ApplicationResponses.Summary::of).toList());
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApplicationResponses.Details> getApplication(@PathVariable Long id) {
        accessGuard.require(Action.ACCESS_APPLICATION);
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        return ResponseEntity.ok(ApplicationResponses.Details.of(app, statusPolling.isOnline(id)));
    }

    @GetMapping("/{id}/stats")
    public ResponseEntity<ApplicationResponses.Stats> getStats(@PathVariable Long id) {
        accessGuard.requireApplication(Action.LIST_APPLICATIONS, id);
        return ResponseEntity.ok(statistics.of(id));
    }

    @GetMapping("/{id}/logs")
    public ResponseEntity<List<ApplicationResponses.LogLine>> getLogs(@PathVariable Long id) {
        accessGuard.requireApplication(Action.LIST_APPLICATIONS, id);
        if (!applicationRepository.existsById(id)) {
            throw new NotFoundException();
        }
        return ResponseEntity.ok(logLineRepository.findByApplicationIdOrderByLineNumberAsc(id).stream()
                .map(ApplicationResponses.LogLine::of)
                .toList());
    }

    // The bodies below are read as maps: ApplicationRequest.from refuses a value that is not text,
    // which Jackson binding would quietly convert.

    @PostMapping("/test-connection")
    public ResponseEntity<?> testConnection(@RequestBody Map<String, Object> body, HttpServletRequest httpRequest) {
        accessGuard.require(Action.UPDATE_APPLICATION);
        try {
            return ResponseEntity.ok(applications.testConnection(ApplicationRequest.from(body), httpRequest));
        } catch (ApplicationService.ConnectionTestFailedException e) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, e.getMessage());
            problem.setType(URI.create("https://errors.watchtower.app/" + ErrorCode.SSH_CONNECTION_FAILED));
            problem.setTitle("Ssh Connection Failed");
            problem.setProperty("code", ErrorCode.SSH_CONNECTION_FAILED);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problem);
        }
    }

    @PostMapping("/check-scripts")
    public ResponseEntity<ApplicationResponses.ScriptCheck> checkScripts(
            @RequestBody Map<String, Object> body, HttpServletRequest httpRequest) {
        accessGuard.require(Action.UPDATE_APPLICATION);
        return ResponseEntity.ok(applications.checkScripts(ApplicationRequest.from(body)));
    }

    @PostMapping("/{id}/check-scripts")
    public ResponseEntity<ApplicationResponses.ScriptCheck> checkScripts(
            @PathVariable Long id, @RequestBody Map<String, Object> body, HttpServletRequest httpRequest) {
        accessGuard.require(Action.UPDATE_APPLICATION);
        return ResponseEntity.ok(applications.checkScripts(id, ApplicationRequest.from(body)));
    }

    @PostMapping
    public ResponseEntity<ApplicationResponses.Saved> createApplication(
            @RequestBody Map<String, Object> body, HttpServletRequest httpRequest) {
        accessGuard.require(Action.CREATE_APPLICATION);
        return saved(applications.create(ApplicationRequest.from(body), httpRequest));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApplicationResponses.Saved> updateApplication(
            @PathVariable Long id, @RequestBody Map<String, Object> body, HttpServletRequest httpRequest) {
        accessGuard.require(Action.UPDATE_APPLICATION);
        return exclusively(id, () -> {
            if (statusPolling.isOnline(id)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
            return saved(applications.update(id, ApplicationRequest.from(body), httpRequest));
        });
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteApplication(@PathVariable Long id, HttpServletRequest httpRequest) {
        accessGuard.require(Action.DELETE_APPLICATION);
        return exclusively(id, () -> {
            if (statusPolling.isOnline(id)) {
                return ResponseEntity.status(HttpStatus.CONFLICT).build();
            }
            applications.delete(id, httpRequest);
            return ResponseEntity.noContent().build();
        });
    }

    @PostMapping("/{id}/start")
    public ResponseEntity<Map<String, Object>> startApplication(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest) {
        accessGuard.requireApplication(Action.CONTROL_APPLICATION, id);
        return exclusively(id, () -> startStop.run(StartStopAction.START, id, idempotencyKey, httpRequest));
    }

    @PostMapping("/{id}/stop")
    public ResponseEntity<Map<String, Object>> stopApplication(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest) {
        accessGuard.requireApplication(Action.CONTROL_APPLICATION, id);
        return exclusively(id, () -> startStop.run(StartStopAction.STOP, id, idempotencyKey, httpRequest));
    }

    /** An empty body, or the warning to show the person saving. */
    private static ResponseEntity<ApplicationResponses.Saved> saved(String warning) {
        return warning == null
                ? ResponseEntity.ok().build()
                : ResponseEntity.ok(new ApplicationResponses.Saved(warning));
    }

    /** Start, stop, edit and delete of one application never overlap (single backend instance). */
    private <T> T exclusively(Long id, Supplier<T> action) {
        if (!busy.add(id)) {
            throw new ApplicationBusyException();
        }
        try {
            return action.get();
        } finally {
            busy.remove(id);
        }
    }
}
