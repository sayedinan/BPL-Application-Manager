package com.bpl.orderapp.admin.maintenance;

/** The stored window, as sent to the browser: both times are ISO-8601 text in UTC. */
record MaintenanceWindowResponse(String startsAt, String endsAt) {

    static MaintenanceWindowResponse from(MaintenanceWindow window) {
        return new MaintenanceWindowResponse(
                window.startsAt().toString(), window.endsAt().toString());
    }
}
