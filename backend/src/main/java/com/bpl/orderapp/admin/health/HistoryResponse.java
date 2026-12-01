package com.bpl.orderapp.admin.health;

import java.util.List;

/**
 * The charts of one application. Empty values are sent as {@code null}.
 *
 * @param availabilityPercent share of checks that succeeded, or null if there were none
 */
record HistoryResponse(
        int hours, int bucketSeconds, long checks, long failedChecks, Double availabilityPercent, List<Point> points) {

    /** The checks of one stretch of time. An average is null if no check reported that value. */
    record Point(
            String t,
            long checks,
            long failedChecks,
            Long avgResponseMs,
            Double avgCpuPercent,
            Double avgMemoryPercent,
            Double avgDiskPercent) {}
}
