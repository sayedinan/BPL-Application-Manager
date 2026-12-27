package com.watchtower.admin.health;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.watchtower.admin.application.ApplicationRepository;
import com.watchtower.admin.common.AccessDeniedAppException;
import com.watchtower.admin.common.InvalidCredentialsException;
import com.watchtower.admin.common.NotFoundException;
import com.watchtower.admin.common.Role;
import com.watchtower.admin.health.HealthConfigService.ConfigRequest;
import com.watchtower.admin.security.AccessGuard.Caller;
import com.watchtower.admin.security.Action;
import com.watchtower.admin.security.Rbac;
import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * REST endpoints for application health (HEALTH-MONITORING.md).
 *
 * <p>Reading health (latest, history and uptime) follows the same rule as the
 * application list: LIST_APPLICATIONS plus the per-application check, so
 * a USER only sees applications they are assigned to. Reading or
 * changing the health configuration, and testing a configuration, are
 * SYS_ADMIN only (ACCESS_APPLICATION / UPDATE_APPLICATION in Rbac); no
 * new Rbac action is needed.
 *
 * <p>Authorization is checked explicitly in this class through
 * {@link Rbac}, not with annotations, so it does not depend on method
 * security being enabled.
 *
 * <p>The API key is write-only: it is encrypted on save and never
 * returned by any endpoint, logged, or written to the audit log.
 */
@RestController
@RequestMapping("/api/v1/applications/{id}/health")
public class HealthController {

    private static final int MIN_HISTORY_HOURS = 1;
    private static final int MAX_HISTORY_HOURS = 720;

    private final HealthConfigService healthConfigService;
    private final HealthReadService healthReadService;
    private final JsonMapper compactMapper;
    private final UserRepository userRepository;
    private final ApplicationRepository applicationRepository;
    private final HealthStatistics healthStatistics;

    public HealthController(
            HealthConfigService healthConfigService,
            HealthReadService healthReadService,
            JsonMapper mapper,
            UserRepository userRepository,
            ApplicationRepository applicationRepository,
            ApplicationHealthHistoryRepository historyRepository) {
        this.healthStatistics = new HealthStatistics(historyRepository);
        this.healthConfigService = healthConfigService;
        this.healthReadService = healthReadService;
        this.compactMapper = mapper.rebuild()
                .changeDefaultPropertyInclusion(inclusion ->
                        JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL))
                .build();
        this.userRepository = userRepository;
        this.applicationRepository = applicationRepository;
    }

    // ------------------------------------------------------------------
    // Reading health: any role that can see this application
    // ------------------------------------------------------------------

    @GetMapping
    public ResponseEntity<HealthResponses.Latest> latest(@PathVariable Long id) {
        requireApplicationAccess(currentCaller(), id);
        return ResponseEntity.ok(healthReadService.latest(id));
    }

    @GetMapping("/history")
    public ResponseEntity<HistoryResponse> history(
            @PathVariable Long id, @RequestParam(defaultValue = "24") int hours) {
        requireApplicationAccess(currentCaller(), id);
        if (hours < MIN_HISTORY_HOURS || hours > MAX_HISTORY_HOURS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "hours must be between " + MIN_HISTORY_HOURS + " and " + MAX_HISTORY_HOURS);
        }
        return ResponseEntity.ok(healthStatistics.history(id, hours, Instant.now()));
    }

    /**
     * Calendar-based availability bars in the caller's timezone.
     * range=day   -> 24 hourly bars for today (00:00 to 23:59:59). On a day when the clocks change,
     *                the 24 bars do not match the real hours exactly.
     * range=week  -> 7 daily bars, today and the 6 days before
     * range=month -> 30 daily bars, today and the 29 days before
     * Bars that have not started yet come back with future=true.
     * tz is an IANA zone id (e.g. Asia/Dhaka); missing or invalid falls
     * back to the server zone.
     */
    @GetMapping("/uptime")
    public ResponseEntity<UptimeResponse> uptime(
            @PathVariable Long id,
            @RequestParam(defaultValue = "day") String range,
            @RequestParam(required = false) String tz) {
        requireApplicationAccess(currentCaller(), id);

        UptimeRange period = UptimeRange.from(range);
        return ResponseEntity.ok(healthStatistics.uptime(id, period, zoneOrDefault(tz), Instant.now()));
    }

    private static ZoneId zoneOrDefault(String tz) {
        try {
            return (tz == null || tz.isBlank()) ? ZoneId.systemDefault() : ZoneId.of(tz.trim());
        } catch (DateTimeException e) {
            return ZoneId.systemDefault();
        }
    }

    // ------------------------------------------------------------------
    // Configuration: SYS_ADMIN only
    // ------------------------------------------------------------------

    @GetMapping("/config")
    public ResponseEntity<HealthResponses.Config> getConfig(@PathVariable Long id) {
        requireAction(currentCaller(), Action.ACCESS_APPLICATION);
        applicationName(id);

        Optional<ApplicationHealthConfig> found = healthConfigService.find(id);
        if (found.isEmpty()) {
            return ResponseEntity.ok(new HealthResponses.Config(false, null));
        }
        ApplicationHealthConfig config = found.get();
        return ResponseEntity.ok(new HealthResponses.Config(
                true,
                new HealthResponses.StoredConfig(
                        config.isEnabled(),
                        config.getUrl(),
                        config.getApiKeyEnc() != null,
                        config.getTlsPinSha256(),
                        config.getPollIntervalSeconds())));
    }

    @PutMapping("/config")
    public ResponseEntity<Void> saveConfig(
            @PathVariable Long id, @RequestBody ConfigRequest req, HttpServletRequest httpRequest) {
        Caller caller = currentCaller();
        requireAction(caller, Action.UPDATE_APPLICATION);
        String appName = applicationName(id);

        healthConfigService.save(id, appName, req, caller, httpRequest);
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/config")
    public ResponseEntity<Void> deleteConfig(@PathVariable Long id, HttpServletRequest httpRequest) {
        Caller caller = currentCaller();
        requireAction(caller, Action.UPDATE_APPLICATION);
        String appName = applicationName(id);

        healthConfigService.delete(id, appName, caller, httpRequest);
        return ResponseEntity.noContent().build();
    }

    /**
     * One-off check of a configuration, without saving anything and
     * without touching online/offline state. Always answers 200: the
     * body's {@code ok} says whether the response was usable, and
     * {@code error} says why not. When the request has no apiKey the
     * stored key is used, so a saved configuration can be re-tested
     * without typing the key again.
     */
    @PostMapping("/test")
    public ResponseEntity<HealthResponses.ConfigTest> test(@PathVariable Long id, @RequestBody ConfigRequest req) {
        requireAction(currentCaller(), Action.UPDATE_APPLICATION);
        String appName = applicationName(id);

        HealthCheckService.TestResult result = healthConfigService.test(id, appName, req);
        Instant certNotAfter = result.certNotAfter();
        return ResponseEntity.ok(new HealthResponses.ConfigTest(
                result.ok(),
                result.httpStatus(),
                result.responseMs(),
                result.status() == null ? null : result.status().name(),
                result.error(),
                certNotAfter == null ? null : certNotAfter.toString(),
                certNotAfter == null ? null : ChronoUnit.DAYS.between(Instant.now(), certNotAfter),
                result.snapshot() == null ? null : compactMapper.valueToTree(result.snapshot())));
    }

    // ------------------------------------------------------------------
    // Caller and access checks (all decisions go through Rbac)
    // ------------------------------------------------------------------

    private Caller currentCaller() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal())) {
            throw new InvalidCredentialsException();
        }
        String username = auth.getName();
        User user = userRepository.findByUsername(username).orElseThrow(InvalidCredentialsException::new);
        return new Caller(user.getId(), username, Role.valueOf(user.getRole()));
    }

    private void requireAction(Caller caller, Action action) {
        if (!Rbac.canAccess(caller.role(), action)) {
            throw new AccessDeniedAppException();
        }
    }

    // Same rule as the application list: coarse gate first, then the
    // per-application check (a USER needs an assignment).
    private void requireApplicationAccess(Caller caller, Long applicationId) {
        requireAction(caller, Action.LIST_APPLICATIONS);
        List<Long> assigned =
                caller.role() == Role.USER ? userRepository.findAssignedApplicationIds(caller.username()) : List.of();
        if (!Rbac.canAccessApplication(caller.role(), assigned, applicationId)) {
            throw new AccessDeniedAppException();
        }
        applicationName(applicationId); // 404 if it does not exist
    }

    private String applicationName(Long applicationId) {
        return applicationRepository.findNameById(applicationId).orElseThrow(NotFoundException::new);
    }
}
