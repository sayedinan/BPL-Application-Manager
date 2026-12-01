package com.bpl.orderapp.admin.health;

import java.util.List;

/**
 * The availability bars of one application. Empty values are sent as {@code null}.
 *
 * @param availabilityPercent share of checks that succeeded, or null if there were none
 */
record UptimeResponse(
        String range, String timeZone, long checks, long failedChecks, Double availabilityPercent, List<Bar> bars) {

    /**
     * One hour or one day.
     *
     * @param future true if the bar has not started yet
     * @param slices equal parts of the bar, earliest first, each written as {@code [checks, failed]}
     */
    record Bar(String start, String end, long checks, long failedChecks, boolean future, List<List<Long>> slices) {}
}
