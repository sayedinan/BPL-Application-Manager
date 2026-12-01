package com.bpl.orderapp.admin.health;

import com.bpl.orderapp.admin.application.ApplicationRepository;
import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.common.AccessDeniedAppException;
import com.bpl.orderapp.admin.common.InvalidCredentialsException;
import com.bpl.orderapp.admin.common.NotFoundException;
import com.bpl.orderapp.admin.common.Role;
import com.bpl.orderapp.admin.common.SshCredentialCipher;
import com.bpl.orderapp.admin.security.Action;
import com.bpl.orderapp.admin.security.Rbac;
import com.bpl.orderapp.admin.status.StatusPollingOrchestrator;
import com.bpl.orderapp.admin.user.User;
import com.bpl.orderapp.admin.user.UserRepository;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(HealthController.class);

    private static final int MIN_HISTORY_HOURS = 1;
    private static final int MAX_HISTORY_HOURS = 720;

    private final SshCredentialCipher cipher;
    private final AuditWriter auditWriter;
    private final HealthCheckService healthCheckService;
    private final HealthReadService healthReadService;
    private final StatusPollingOrchestrator statusPolling;
    private final ObjectMapper compactMapper;
    private final UserRepository userRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationHealthConfigRepository configRepository;
    private final ApplicationHealthLatestRepository latestRepository;
    private final HealthStatistics healthStatistics;

    public HealthController(
            SshCredentialCipher cipher,
            AuditWriter auditWriter,
            HealthCheckService healthCheckService,
            HealthReadService healthReadService,
            StatusPollingOrchestrator statusPolling,
            ObjectMapper mapper,
            UserRepository userRepository,
            ApplicationRepository applicationRepository,
            ApplicationHealthConfigRepository configRepository,
            ApplicationHealthLatestRepository latestRepository,
            ApplicationHealthHistoryRepository historyRepository) {
        this.healthStatistics = new HealthStatistics(historyRepository);
        this.latestRepository = latestRepository;
        this.configRepository = configRepository;
        this.cipher = cipher;
        this.auditWriter = auditWriter;
        this.healthCheckService = healthCheckService;
        this.healthReadService = healthReadService;
        this.statusPolling = statusPolling;
        this.compactMapper = mapper.copy().setSerializationInclusion(JsonInclude.Include.NON_NULL);
        this.userRepository = userRepository;
        this.applicationRepository = applicationRepository;
    }

    /**
     * Body for saving and testing a health configuration.
     *
     * <p>{@code apiKey}: null keeps the stored key, an empty string
     * removes it, anything else replaces it.
     * {@code tlsPinSha256}: null or empty means no pin (normal
     * certificate verification).
     */
    public record ConfigRequest(
            Boolean enabled, String url, String apiKey, String tlsPinSha256, Integer pollIntervalSeconds) {}

    // ------------------------------------------------------------------
    // Reading health: any role that can see this application
    // ------------------------------------------------------------------

    @GetMapping
    public ResponseEntity<Map<String, Object>> latest(@PathVariable Long id) {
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
    public ResponseEntity<Map<String, Object>> getConfig(@PathVariable Long id) {
        requireAction(currentCaller(), Action.ACCESS_APPLICATION);
        applicationName(id);

        Map<String, Object> body = new LinkedHashMap<>();
        java.util.Optional<ApplicationHealthConfig> found = configRepository.findById(id);
        if (found.isEmpty()) {
            body.put("configured", false);
            return ResponseEntity.ok(body);
        }
        ApplicationHealthConfig config = found.get();
        body.put("configured", true);
        body.put("enabled", config.isEnabled());
        body.put("url", config.getUrl());
        body.put("hasApiKey", config.getApiKeyEnc() != null);
        body.put("tlsPinSha256", config.getTlsPinSha256());
        body.put("pollIntervalSeconds", config.getPollIntervalSeconds());
        return ResponseEntity.ok(body);
    }

    @PutMapping("/config")
    public ResponseEntity<Void> saveConfig(
            @PathVariable Long id, @RequestBody ConfigRequest req, HttpServletRequest httpRequest) {
        Caller caller = currentCaller();
        requireAction(caller, Action.UPDATE_APPLICATION);
        String appName = applicationName(id);

        boolean enabled = req.enabled() == null || req.enabled();
        if (!enabled) {
            requireOffline(id);
        }
        String url = HealthConfigRules.validateUrl(req.url());
        String pin = HealthConfigRules.validatePin(req.tlsPinSha256(), url);
        int interval = HealthConfigRules.validateInterval(req.pollIntervalSeconds());

        // null = keep the stored key, "" = remove it, anything else = replace it.
        boolean keyProvided = req.apiKey() != null;
        String encryptedKey = null;
        String keyAction = "unchanged";
        if (keyProvided) {
            String key = HealthConfigRules.validateApiKey(req.apiKey());
            encryptedKey = key.isEmpty() ? null : cipher.encrypt(key);
            keyAction = key.isEmpty() ? "removed" : "set";
        }

        // Upsert: update the existing row, or create it. The stored API key is
        // only touched when the request carried one (null = keep, "" = remove).
        ApplicationHealthConfig config = configRepository.findById(id).orElseGet(() -> new ApplicationHealthConfig(id));
        if (!keyProvided) {
            HealthConfigRules.requireSameOriginForSavedKey(config, url);
        }
        config.apply(enabled, url, pin, interval);
        if (keyProvided) {
            config.setApiKeyEnc(encryptedKey);
        }
        configRepository.save(config);

        // No secrets and no URL in the audit detail.
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("change", "health_config");
        detail.put("enabled", enabled);
        detail.put(
                "tls",
                !url.toLowerCase(Locale.ROOT).startsWith("https") ? "none" : (pin != null ? "pinned" : "verified"));
        detail.put("apiKey", keyAction);
        detail.put("pollIntervalSeconds", interval);
        audit(caller, id, appName, detail, httpRequest);
        // The application may have to move between the SSH and the health threads.
        healthCheckService.resetSchedule(id);
        statusPolling.startPolling(id);
        healthReadService.publish(id);
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/config")
    public ResponseEntity<Void> deleteConfig(@PathVariable Long id, HttpServletRequest httpRequest) {
        Caller caller = currentCaller();
        requireAction(caller, Action.UPDATE_APPLICATION);
        String appName = applicationName(id);

        if (!configRepository.existsById(id)) {
            throw new NotFoundException();
        }
        requireOffline(id);
        configRepository.deleteById(id);
        latestRepository.deleteById(id); // no-op if there is no latest row

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("change", "health_config_removed");
        audit(caller, id, appName, detail, httpRequest);
        healthCheckService.resetSchedule(id);
        statusPolling.startPolling(id);
        healthReadService.publish(id);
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
    public ResponseEntity<Map<String, Object>> test(@PathVariable Long id, @RequestBody ConfigRequest req) {
        requireAction(currentCaller(), Action.UPDATE_APPLICATION);
        String appName = applicationName(id);

        String url = HealthConfigRules.validateUrl(req.url());
        String pin = HealthConfigRules.validatePin(req.tlsPinSha256(), url);

        String apiKey;
        if (req.apiKey() == null) {
            apiKey = configRepository
                    .findById(id)
                    .map(saved -> {
                        HealthConfigRules.requireSameOriginForSavedKey(saved, url);
                        return saved;
                    })
                    .map(ApplicationHealthConfig::getApiKeyEnc)
                    .map(cipher::decrypt)
                    .orElse(null);
        } else {
            apiKey = HealthConfigRules.validateApiKey(req.apiKey());
        }

        HealthCheckService.TestResult result = healthCheckService.test(url, apiKey, pin, appName);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", result.ok());
        body.put("httpStatus", result.httpStatus());
        body.put("responseMs", result.responseMs());
        body.put("status", result.status() == null ? null : result.status().name());
        body.put("error", result.error());
        body.put(
                "sslNotAfter",
                result.certNotAfter() == null ? null : result.certNotAfter().toString());
        body.put(
                "sslDaysRemaining",
                result.certNotAfter() == null ? null : ChronoUnit.DAYS.between(Instant.now(), result.certNotAfter()));
        body.put("snapshot", result.snapshot() == null ? null : compactMapper.valueToTree(result.snapshot()));
        return ResponseEntity.ok(body);
    }

    /**
     * Online/Offline only changes through health checks. Without them an online
     * application would stay online for good, and so could not be stopped, edited
     * or deleted.
     */
    private void requireOffline(Long applicationId) {
        if (statusPolling.isOnline(applicationId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Stop the application before turning off or removing health monitoring.");
        }
    }

    // ------------------------------------------------------------------
    // Caller and access checks (all decisions go through Rbac)
    // ------------------------------------------------------------------

    private record Caller(String username, Role role) {}

    private Caller currentCaller() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal())) {
            throw new InvalidCredentialsException();
        }
        String username = auth.getName();
        User user = userRepository.findByUsername(username).orElseThrow(InvalidCredentialsException::new);
        return new Caller(username, Role.valueOf(user.getRole()));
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

    // ------------------------------------------------------------------

    // Audit is best-effort here, as in ApplicationController: a failed
    // audit write is logged and does not undo the change.
    private void audit(
            Caller caller,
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
            log.warn("Audit write failed for health config change (application id={})", applicationId, e);
        }
    }
}
