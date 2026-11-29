package com.bpl.orderapp.admin.audit;

import java.util.LinkedHashMap;
import java.util.Map;

/** One audit entry as the web app receives it, over REST and on the live topic. */
final class AuditRows {

    private AuditRows() {}

    static Map<String, Object> of(AuditLog entry) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", entry.getId());
        row.put("timestamp", entry.getTimestamp().toString());
        row.put("actorUsername", entry.getActorUsername());
        row.put("actorRole", entry.getActorRole());
        row.put("actionType", entry.getActionType());
        row.put("targetApplicationId", entry.getTargetApplicationId());
        row.put("targetApplicationName", entry.getTargetApplicationName());
        row.put("targetUserId", entry.getTargetUserId());
        row.put("detail", entry.getDetail());
        row.put("result", entry.getResult());
        row.put("sourceIp", entry.getSourceIp());
        return row;
    }
}
