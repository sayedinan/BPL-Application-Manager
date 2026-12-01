package com.bpl.orderapp.admin.health;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/** Turns the stored health checks of an application into the numbers behind its charts and bars. */
final class HealthStatistics {

    private static final int HISTORY_TARGET_POINTS = 240;

    private final ApplicationHealthHistoryRepository historyRepository;

    HealthStatistics(ApplicationHealthHistoryRepository historyRepository) {
        this.historyRepository = historyRepository;
    }

    /** The last {@code hours} hours before {@code now}, as chart points. */
    HistoryResponse history(Long applicationId, int hours, Instant now) {
        // About 240 points whatever the window, but never finer than one minute.
        int bucketSeconds = Math.max(60, (hours * 3600 / HISTORY_TARGET_POINTS) / 60 * 60);
        Instant since = now.minusSeconds(hours * 3600L);

        List<HistoryResponse.Point> points = new ArrayList<>();
        long checks = 0;
        long failed = 0;
        // The columns are listed on findBuckets.
        for (Object[] row : historyRepository.findBuckets(applicationId, since, bucketSeconds)) {
            HistoryResponse.Point point = new HistoryResponse.Point(
                    Instant.ofEpochSecond(number(row[0])).toString(),
                    number(row[1]),
                    number(row[2]),
                    row[3] == null ? null : Math.round(((Number) row[3]).doubleValue()),
                    oneDecimal(row[4]),
                    oneDecimal(row[5]),
                    oneDecimal(row[6]));
            checks += point.checks();
            failed += point.failedChecks();
            points.add(point);
        }
        return new HistoryResponse(hours, bucketSeconds, checks, failed, availabilityPercent(checks, failed), points);
    }

    /** One bar for each hour of today, or for each of the last days, in the caller's time zone. */
    UptimeResponse uptime(Long applicationId, UptimeRange range, ZoneId zone, Instant now) {
        LocalDate today = now.atZone(zone).toLocalDate();
        List<UptimeResponse.Bar> bars = new ArrayList<>();
        long checks = 0;
        long failed = 0;
        for (int i = 0; i < range.bars; i++) {
            Instant start;
            Instant end;
            if (range == UptimeRange.DAY) {
                ZonedDateTime hour = today.atStartOfDay(zone).plusHours(i);
                start = hour.toInstant();
                end = hour.plusHours(1).toInstant();
            } else {
                LocalDate day = today.minusDays(range.bars - 1L - i);
                start = day.atStartOfDay(zone).toInstant();
                end = day.plusDays(1).atStartOfDay(zone).toInstant();
            }
            UptimeResponse.Bar bar = bar(applicationId, start, end, range.slicesPerBar, start.isAfter(now));
            checks += bar.checks();
            failed += bar.failedChecks();
            bars.add(bar);
        }
        return new UptimeResponse(
                range.text(), zone.getId(), checks, failed, availabilityPercent(checks, failed), bars);
    }

    private UptimeResponse.Bar bar(Long applicationId, Instant start, Instant end, int sliceCount, boolean future) {
        long sliceSeconds = (end.getEpochSecond() - start.getEpochSecond()) / sliceCount;
        long[] checks = new long[sliceCount];
        long[] failed = new long[sliceCount];
        if (!future) {
            for (Object[] row : historyRepository.findUptimeSlices(
                    applicationId, start, end, start.getEpochSecond(), sliceSeconds)) {
                int slot = Math.max(0, Math.min(sliceCount - 1, ((Number) row[0]).intValue()));
                checks[slot] += number(row[1]);
                failed[slot] += number(row[2]);
            }
        }
        long totalChecks = 0;
        long totalFailed = 0;
        List<List<Long>> slices = new ArrayList<>();
        for (int k = 0; k < sliceCount; k++) {
            totalChecks += checks[k];
            totalFailed += failed[k];
            slices.add(List.of(checks[k], failed[k]));
        }
        return new UptimeResponse.Bar(start.toString(), end.toString(), totalChecks, totalFailed, future, slices);
    }

    private static long number(Object value) {
        return ((Number) value).longValue();
    }

    private static Double availabilityPercent(long checks, long failed) {
        // The cast to Double matters: with a plain "? null : double" Java would try to unbox the null.
        return checks == 0 ? null : Double.valueOf(Math.round(1000.0 * (checks - failed) / checks) / 10.0);
    }

    // Null stays null, so a bucket without a reading draws as a gap in the chart.
    private static Double oneDecimal(Object value) {
        return value == null ? null : Double.valueOf(Math.round(((Number) value).doubleValue() * 10.0) / 10.0);
    }
}
