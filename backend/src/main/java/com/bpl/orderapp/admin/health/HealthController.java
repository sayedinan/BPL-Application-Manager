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
import java.net.URI;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
 * <p>Reading health (latest and history) follows the same rule as the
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

    private static final int DEFAULT_INTERVAL_SECONDS = 10;
    private static final int MIN_INTERVAL_SECONDS = 3;
    private static final int MAX_INTERVAL_SECONDS = 300;
    private static final int MAX_URL_LENGTH = 2048;
    private static final int MAX_API_KEY_LENGTH = 512;
    private static final int MIN_HISTORY_HOURS = 1;
    private static final int MAX_HISTORY_HOURS = 720;
    private static final int HISTORY_TARGET_POINTS = 240;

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
    private final ApplicationHealthHistoryRepository historyRepository;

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
        this.historyRepository = historyRepository;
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
    public ResponseEntity<Map<String, Object>> history(
            @PathVariable Long id, @RequestParam(defaultValue = "24") int hours) {
        requireApplicationAccess(currentCaller(), id);
        if (hours < MIN_HISTORY_HOURS || hours > MAX_HISTORY_HOURS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "hours must be between " + MIN_HISTORY_HOURS + " and " + MAX_HISTORY_HOURS);
        }
        // About 240 points whatever the window, but never finer than one minute.
        int bucketSeconds = Math.max(60, (hours * 3600 / HISTORY_TARGET_POINTS) / 60 * 60);
        Instant since = Instant.now().minusSeconds(hours * 3600L);

        List<Object[]> rows = historyRepository.findBuckets(id, since, bucketSeconds);

        List<Map<String, Object>> points = new ArrayList<>();
        long totalChecks = 0;
        long totalFailed = 0;
        for (Object[] row : rows) {
            long checks = ((Number) row[1]).longValue();
            long failed = ((Number) row[2]).longValue();
            totalChecks += checks;
            totalFailed += failed;
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("t", Instant.ofEpochSecond(((Number) row[0]).longValue()).toString());
            point.put("checks", checks);
            point.put("failedChecks", failed);
            point.put("avgResponseMs", row[3] == null ? null : Math.round(((Number) row[3]).doubleValue()));
            point.put("avgCpuPercent", oneDecimal(row[4]));
            point.put("avgMemoryPercent", oneDecimal(row[5]));
            point.put("avgDiskPercent", oneDecimal(row[6]));
            points.add(point);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("hours", hours);
        body.put("bucketSeconds", bucketSeconds);
        body.put("checks", totalChecks);
        body.put("failedChecks", totalFailed);
        // Share of checks that succeeded; null when there is no data yet.
        body.put(
                "availabilityPercent",
                totalChecks == 0 ? null : Math.round(1000.0 * (totalChecks - totalFailed) / totalChecks) / 10.0);
        body.put("points", points);
        return ResponseEntity.ok(body);
    }

    /**
     * Calendar-based availability bars in the caller's timezone.
     * range=day   -> 24 hourly bars for today (00:00 to 23:59:59)
     * range=week  -> 7 daily bars, today and the 6 days before
     * range=month -> 30 daily bars, today and the 29 days before
     * Bars that have not started yet come back with future=true.
     * tz is an IANA zone id (e.g. Asia/Dhaka); missing or invalid falls
     * back to the server zone.
     */
    @GetMapping("/uptime")
    public ResponseEntity<Map<String, Object>> uptime(
            @PathVariable Long id,
            @RequestParam(defaultValue = "day") String range,
            @RequestParam(required = false) String tz) {
        requireApplicationAccess(currentCaller(), id);

        boolean hourly;
        int count;
        switch (range) {
            case "day" -> {
                hourly = true;
                count = 24;
            }
            case "week" -> {
                hourly = false;
                count = 7;
            }
            case "month" -> {
                hourly = false;
                count = 30;
            }
            default -> throw badRequest("range must be day, week or month");
        }

        ZoneId zone;
        try {
            zone = (tz == null || tz.isBlank()) ? ZoneId.systemDefault() : ZoneId.of(tz.trim());
        } catch (DateTimeException e) {
            zone = ZoneId.systemDefault();
        }

        Instant now = Instant.now();
        LocalDate today = now.atZone(zone).toLocalDate();

        List<Map<String, Object>> bars = new ArrayList<>();
        long totalChecks = 0;
        long totalFailed = 0;
        for (int i = 0; i < count; i++) {
            Instant start;
            Instant end;
            if (hourly) {
                ZonedDateTime s = today.atStartOfDay(zone).plusHours(i);
                start = s.toInstant();
                end = s.plusHours(1).toInstant();
            } else {
                LocalDate day = today.minusDays(count - 1L - i);
                start = day.atStartOfDay(zone).toInstant();
                end = day.plusDays(1).atStartOfDay(zone).toInstant();
            }
            boolean future = start.isAfter(now);
            int sliceCount = hourly ? 12 : 24;
            long sliceSeconds = (end.getEpochSecond() - start.getEpochSecond()) / sliceCount;
            long[] sliceChecks = new long[sliceCount];
            long[] sliceFailed = new long[sliceCount];
            if (!future) {
                List<Object[]> rows =
                        historyRepository.findUptimeSlices(id, start, end, start.getEpochSecond(), sliceSeconds);
                for (Object[] row : rows) {
                    int slot = Math.max(0, Math.min(sliceCount - 1, ((Number) row[0]).intValue()));
                    sliceChecks[slot] += ((Number) row[1]).longValue();
                    sliceFailed[slot] += ((Number) row[2]).longValue();
                }
            }
            long checks = 0;
            long failed = 0;
            List<List<Long>> slices = new ArrayList<>();
            for (int k = 0; k < sliceCount; k++) {
                checks += sliceChecks[k];
                failed += sliceFailed[k];
                slices.add(List.of(sliceChecks[k], sliceFailed[k]));
            }
            totalChecks += checks;
            totalFailed += failed;

            Map<String, Object> bar = new LinkedHashMap<>();
            bar.put("start", start.toString());
            bar.put("end", end.toString());
            bar.put("checks", checks);
            bar.put("failedChecks", failed);
            bar.put("future", future);
            bar.put("slices", slices);
            bars.add(bar);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("range", range);
        body.put("timeZone", zone.getId());
        body.put("checks", totalChecks);
        body.put("failedChecks", totalFailed);
        body.put(
                "availabilityPercent",
                totalChecks == 0 ? null : Math.round(1000.0 * (totalChecks - totalFailed) / totalChecks) / 10.0);
        body.put("bars", bars);
        return ResponseEntity.ok(body);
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
        String url = validateUrl(req.url());
        String pin = validatePin(req.tlsPinSha256(), url);
        int interval = validateInterval(req.pollIntervalSeconds());

        // null = keep the stored key, "" = remove it, anything else = replace it.
        boolean keyProvided = req.apiKey() != null;
        String encryptedKey = null;
        String keyAction = "unchanged";
        if (keyProvided) {
            String key = validateApiKey(req.apiKey());
            encryptedKey = key.isEmpty() ? null : cipher.encrypt(key);
            keyAction = key.isEmpty() ? "removed" : "set";
        }

        // Upsert: update the existing row, or create it. The stored API key is
        // only touched when the request carried one (null = keep, "" = remove).
        ApplicationHealthConfig config = configRepository.findById(id).orElseGet(() -> new ApplicationHealthConfig(id));
        if (!keyProvided) {
            requireSameOriginForSavedKey(config, url);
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

        String url = validateUrl(req.url());
        String pin = validatePin(req.tlsPinSha256(), url);

        String apiKey;
        if (req.apiKey() == null) {
            apiKey = configRepository
                    .findById(id)
                    .map(saved -> {
                        requireSameOriginForSavedKey(saved, url);
                        return saved;
                    })
                    .map(ApplicationHealthConfig::getApiKeyEnc)
                    .map(cipher::decrypt)
                    .orElse(null);
        } else {
            apiKey = validateApiKey(req.apiKey());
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

    // ------------------------------------------------------------------
    // Validation. Each returns the cleaned value or throws a 400.
    // ------------------------------------------------------------------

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

    /**
     * The saved key is write-only. Sending it somewhere new would hand it to
     * whoever runs that address, so another origin needs the key typed again.
     */
    private static void requireSameOriginForSavedKey(ApplicationHealthConfig saved, String url) {
        if (saved.getApiKeyEnc() != null && !origin(saved.getUrl()).equals(origin(url))) {
            throw badRequest(
                    "The URL's scheme, host or port changed. Enter the API key again, " + "or remove the saved key.");
        }
    }

    private static String origin(String url) {
        URI uri = URI.create(url);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort() != -1 ? uri.getPort() : (scheme.equals("https") ? 443 : 80);
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
    }

    private static String validateUrl(String raw) {
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty() || url.length() > MAX_URL_LENGTH) {
            throw badRequest("url is required (at most " + MAX_URL_LENGTH + " characters)");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw badRequest("url is not a valid URL");
        }
        String scheme = uri.getScheme();
        boolean schemeOk = scheme != null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"));
        if (!schemeOk || uri.getHost() == null) {
            throw badRequest("url must start with http:// or https:// and include a host");
        }
        if (uri.getPort() != -1 && (uri.getPort() < 1 || uri.getPort() > 65535)) {
            throw badRequest("url has an invalid port (use 1 to 65535)");
        }
        if (uri.getUserInfo() != null) {
            throw badRequest("url must not contain a user name or password; use the API key field");
        }
        return url;
    }

    // Accepts the usual openssl style (upper case, with colons) and
    // stores lower-case hex without separators, as the column requires.
    private static String validatePin(String raw, String url) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String pin = raw.replace(":", "").replaceAll("\\s", "").toLowerCase(Locale.ROOT);
        if (!pin.matches("[0-9a-f]{64}")) {
            throw badRequest("tlsPinSha256 must be a SHA-256 fingerprint (64 hex characters)");
        }
        if (!url.toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw badRequest("A certificate fingerprint can only be used with an https:// url");
        }
        return pin;
    }

    private static int validateInterval(Integer raw) {
        int interval = raw == null ? DEFAULT_INTERVAL_SECONDS : raw;
        if (interval < MIN_INTERVAL_SECONDS || interval > MAX_INTERVAL_SECONDS) {
            throw badRequest(
                    "pollIntervalSeconds must be between " + MIN_INTERVAL_SECONDS + " and " + MAX_INTERVAL_SECONDS);
        }
        return interval;
    }

    // Returns the trimmed key; an empty result means "no key".
    private static String validateApiKey(String raw) {
        String key = raw.trim();
        if (key.length() > MAX_API_KEY_LENGTH) {
            throw badRequest("apiKey must be at most " + MAX_API_KEY_LENGTH + " characters");
        }
        for (int i = 0; i < key.length(); i++) {
            if (Character.isISOControl(key.charAt(i))) {
                throw badRequest("apiKey must not contain control characters or line breaks");
            }
        }
        return key;
    }

    // Null stays null, so a bucket without a reading draws as a gap in the chart.
    private static Double oneDecimal(Object value) {
        return value == null ? null : Math.round(((Number) value).doubleValue() * 10.0) / 10.0;
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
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
