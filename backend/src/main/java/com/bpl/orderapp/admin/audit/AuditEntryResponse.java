package com.bpl.orderapp.admin.audit;

import java.util.Map;
import java.util.UUID;

/**
 * One audit entry as the browser receives it, both from the API and from the live feed.
 *
 * <p>Empty values are sent as {@code null}, not left out. {@code timestamp} is ISO-8601 text in UTC.
 * {@code detail} differs from one action to another, so it stays a free-form map.
 */
record AuditEntryResponse(
        Long id,
        String timestamp,
        String actorUsername,
        String actorRole,
        String actionType,
        Long targetApplicationId,
        String targetApplicationName,
        UUID targetUserId,
        Map<String, Object> detail,
        String result,
        String sourceIp) {

    static AuditEntryResponse from(AuditLog entry) {
        return new AuditEntryResponse(
                entry.getId(),
                entry.getTimestamp().toString(),
                entry.getActorUsername(),
                entry.getActorRole(),
                entry.getActionType(),
                entry.getTargetApplicationId(),
                entry.getTargetApplicationName(),
                entry.getTargetUserId(),
                entry.getDetail(),
                entry.getResult(),
                entry.getSourceIp());
    }
}
