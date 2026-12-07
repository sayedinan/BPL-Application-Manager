package com.watchtower.admin.health;

import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.common.NotFoundException;
import com.watchtower.admin.common.Role;
import com.watchtower.admin.common.SshCredentialCipher;
import com.watchtower.admin.status.StatusPollingOrchestrator;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Saves, deletes, reads and tests the health configuration of an application.
 *
 * <p>Contract: the caller has already checked authorization and that the
 * application exists. Validation errors, the 404 and the 409 "stop the
 * application first" are thrown as exceptions before anything is stored.
 *
 * <p>Deliberately not {@code @Transactional}: each repository call commits
 * on its own, so the side effects (reschedule, polling, WebSocket push) run
 * after the change is committed. The audit write is best-effort. The API key
 * is encrypted on save and never logged or audited.
 */
@Service
public class HealthConfigService {

    private final SshCredentialCipher cipher;
    private final AuditWriter auditWriter;
    private final HealthCheckService healthCheckService;
    private final HealthReadService healthReadService;
    private final StatusPollingOrchestrator statusPolling;
    private final ApplicationHealthConfigRepository configRepository;
    private final ApplicationHealthLatestRepository latestRepository;

    public HealthConfigService(
            SshCredentialCipher cipher,
            AuditWriter auditWriter,
            HealthCheckService healthCheckService,
            HealthReadService healthReadService,
            StatusPollingOrchestrator statusPolling,
            ApplicationHealthConfigRepository configRepository,
            ApplicationHealthLatestRepository latestRepository) {
        this.cipher = cipher;
        this.auditWriter = auditWriter;
        this.healthCheckService = healthCheckService;
        this.healthReadService = healthReadService;
        this.statusPolling = statusPolling;
        this.configRepository = configRepository;
        this.latestRepository = latestRepository;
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

    /** Who is making the change, for the audit log. */
    record Caller(String username, Role role) {}

    Optional<ApplicationHealthConfig> find(Long id) {
        return configRepository.findById(id);
    }

    void save(Long id, String appName, ConfigRequest req, Caller caller, HttpServletRequest http) {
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
        detail.put("tls", tlsMode(url, pin));
        detail.put("apiKey", keyAction);
        detail.put("pollIntervalSeconds", interval);
        audit(caller, id, appName, detail, http);
        afterChange(id);
    }

    void delete(Long id, String appName, Caller caller, HttpServletRequest http) {
        if (!configRepository.existsById(id)) {
            throw new NotFoundException();
        }
        requireOffline(id);
        configRepository.deleteById(id);
        latestRepository.deleteById(id); // no-op if there is no latest row

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("change", "health_config_removed");
        audit(caller, id, appName, detail, http);
        afterChange(id);
    }

    /**
     * One-off check of a configuration, without saving anything. When the
     * request has no apiKey the stored key is used.
     */
    HealthCheckService.TestResult test(Long id, String appName, ConfigRequest req) {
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
        return healthCheckService.test(url, apiKey, pin, appName);
    }

    private static String tlsMode(String url, String pin) {
        if (!url.toLowerCase(Locale.ROOT).startsWith("https")) {
            return "none";
        }
        return pin != null ? "pinned" : "verified";
    }

    private void afterChange(Long id) {
        // The application may have to move between the SSH and the health threads.
        healthCheckService.resetSchedule(id);
        statusPolling.startPolling(id);
        healthReadService.publish(id);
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

    // Audit is best-effort here, as in ApplicationController: a failed
    // audit write is logged and does not undo the change.
    private void audit(
            Caller caller,
            Long applicationId,
            String appName,
            Map<String, Object> detail,
            HttpServletRequest httpRequest) {
        AuditWriter.bestEffort(
                "health config change (application id=" + applicationId + ")",
                () -> auditWriter.write(
                        "UPDATE_APPLICATION",
                        caller.username(),
                        caller.role().name(),
                        applicationId,
                        appName,
                        null,
                        detail,
                        "SUCCESS",
                        httpRequest));
    }
}
