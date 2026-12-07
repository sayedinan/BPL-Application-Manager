package com.watchtower.admin.health;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * JSON bodies of the health endpoints. Unwrapped parts that are null add no
 * keys, so the JSON only has the fields that apply (no config, config but no
 * check yet, or a full reading).
 */
public final class HealthResponses {

    private HealthResponses() {}

    /** Latest health; also the WebSocket message. {@code monitoring} is null when there is no health config. */
    public record Latest(
            @JsonUnwrapped Maintenance maintenance,
            boolean monitored,
            @JsonUnwrapped Monitoring monitoring) {}

    /** An open maintenance window. */
    public record Maintenance(
            String maintenanceStartsAt, String maintenanceUntil, String maintenanceNote, String maintenanceBy) {}

    /** {@code checkedAt} is null (but still emitted) and {@code reading} is null until the first check lands. */
    public record Monitoring(
            int pollIntervalSeconds,
            String checkedAt,
            @JsonUnwrapped Reading reading) {}

    /** The result of the last check. */
    public record Reading(
            boolean reachable,
            Integer httpStatus,
            Integer responseMs,
            String status,
            String error,
            int consecutiveFailures,
            String sslNotAfter,
            Long sslDaysRemaining,
            JsonNode snapshot) {}

    /** Stored configuration; {@code stored} is null when nothing is configured. */
    public record Config(boolean configured, @JsonUnwrapped StoredConfig stored) {}

    /** The API key is never returned, only whether one is stored. */
    public record StoredConfig(
            boolean enabled, String url, boolean hasApiKey, String tlsPinSha256, int pollIntervalSeconds) {}

    /** Result of a one-off test of a configuration. */
    public record ConfigTest(
            boolean ok,
            Integer httpStatus,
            Long responseMs,
            String status,
            String error,
            String sslNotAfter,
            Long sslDaysRemaining,
            JsonNode snapshot) {}
}
