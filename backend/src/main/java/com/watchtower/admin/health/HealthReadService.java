package com.watchtower.admin.health;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.watchtower.admin.maintenance.ApplicationMaintenanceRepository;
import com.watchtower.admin.websocket.WebSocketBroadcast;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Builds the "latest health" view of one application and pushes it to
 * the browsers watching it.
 *
 * <p>One builder serves both ways of getting the data, so the REST
 * response ({@code GET /applications/{id}/health}) and the WebSocket
 * message ({@code /topic/application-health/{id}}) always have exactly
 * the same shape and the frontend handles them with one code path.
 *
 * <p>Pushing is best-effort. Nothing waits on a browser, a failed push
 * is only logged, and the frontend still polls as a safety net.
 */
@Component
public class HealthReadService {

    private static final Logger log = LoggerFactory.getLogger(HealthReadService.class);

    private final ObjectMapper mapper;
    private final WebSocketBroadcast broadcast;
    private final ApplicationHealthConfigRepository configRepository;
    private final ApplicationHealthLatestRepository latestRepository;
    private final ApplicationMaintenanceRepository maintenanceRepository;

    public HealthReadService(
            ObjectMapper mapper,
            WebSocketBroadcast broadcast,
            ApplicationHealthConfigRepository configRepository,
            ApplicationHealthLatestRepository latestRepository,
            ApplicationMaintenanceRepository maintenanceRepository) {
        this.maintenanceRepository = maintenanceRepository;
        this.latestRepository = latestRepository;
        this.configRepository = configRepository;
        this.mapper = mapper;
        this.broadcast = broadcast;
    }

    /** The latest health of an application; {@code monitored} is false when it has no health config. */
    public HealthResponses.Latest latest(Long applicationId) {
        // An open maintenance window (alerts held back) is shown for every
        // application, whether or not it is monitored through a health endpoint.
        HealthResponses.Maintenance maintenance = maintenanceRepository
                .findByApplicationIdAndEndsAtAfter(applicationId, Instant.now())
                .map(window -> new HealthResponses.Maintenance(
                        window.getStartsAt().toString(),
                        window.getEndsAt().toString(),
                        window.getNote(),
                        window.getStartedBy()))
                .orElse(null);
        Optional<ApplicationHealthConfig> config = configRepository.findById(applicationId);
        if (config.isEmpty()) {
            return new HealthResponses.Latest(maintenance, false, null);
        }
        int interval = config.get().getPollIntervalSeconds();
        boolean monitored = config.get().isEnabled();

        Optional<ApplicationHealthLatest> found = latestRepository.findById(applicationId);
        if (found.isEmpty()) {
            // Configured, first check hasn't landed yet: checkedAt is null.
            return new HealthResponses.Latest(
                    maintenance, monitored, new HealthResponses.Monitoring(interval, null, null));
        }
        ApplicationHealthLatest row = found.get();
        Instant sslNotAfter = row.getSslNotAfter();
        HealthResponses.Reading reading = new HealthResponses.Reading(
                row.isReachable(),
                row.getHttpStatus(),
                row.getResponseMs(),
                row.getStatus(),
                row.getError(),
                row.getConsecutiveFailures(),
                sslNotAfter == null ? null : sslNotAfter.toString(),
                sslNotAfter == null ? null : ChronoUnit.DAYS.between(Instant.now(), sslNotAfter),
                parseJson(row.getPayload()));
        return new HealthResponses.Latest(
                maintenance,
                monitored,
                new HealthResponses.Monitoring(interval, row.getCheckedAt().toString(), reading));
    }

    /** Sends the application's current health to everyone subscribed to it. */
    public void publish(Long applicationId) {
        try {
            broadcast.broadcastHealth(applicationId, latest(applicationId));
        } catch (RuntimeException e) {
            log.warn("Could not push health for application id={}", applicationId, e);
        }
    }

    /** The stored snapshot, which the database keeps as JSON text. Null if there is none or it is unreadable. */
    private JsonNode parseJson(String json) {
        if (json == null) {
            return null;
        }
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }
}
