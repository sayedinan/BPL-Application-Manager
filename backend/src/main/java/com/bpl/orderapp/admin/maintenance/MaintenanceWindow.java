package com.bpl.orderapp.admin.maintenance;

import java.time.Instant;

/**
 * A maintenance window that has passed {@link MaintenanceWindowRules}.
 *
 * @param note what the work is, or {@code null}
 */
record MaintenanceWindow(Instant startsAt, Instant endsAt, String note) {}
