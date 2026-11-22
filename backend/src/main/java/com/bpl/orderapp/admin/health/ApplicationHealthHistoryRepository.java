package com.bpl.orderapp.admin.health;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public interface ApplicationHealthHistoryRepository
        extends JpaRepository<ApplicationHealthHistory, Long> {

    /** Nightly retention cleanup. Returns the number of rows removed. */
    @Modifying
    @Transactional
    @Query("delete from ApplicationHealthHistory h where h.checkedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);

    // ------------------------------------------------------------------
    // Chart and uptime aggregates. The raw rows come from one portable JPQL
    // query and the bucketing is done in Java, so no database-specific SQL
    // (epoch maths, COUNT(*) FILTER) is needed.
    // ------------------------------------------------------------------

    /** Columns: [0] checkedAt, [1] reachable, [2] status, [3] responseMs, [4] cpu, [5] memory, [6] disk. */
    @Query("""
        select h.checkedAt, h.reachable, h.status, h.responseMs,
               h.cpuPercent, h.memoryPercent, h.diskPercent
        from ApplicationHealthHistory h
        where h.applicationId = :applicationId
          and h.checkedAt >= :from and h.checkedAt < :to
        """)
    List<Object[]> findRawRows(@Param("applicationId") Long applicationId,
                               @Param("from") Instant from,
                               @Param("to") Instant to);

    private static boolean isFailed(Object[] r) {
        return !((Boolean) r[1]) || r[2] == null || "DOWN".equals(r[2]);
    }

    /**
     * Charts: one row per time bucket, ordered by bucket.
     * Columns: [0] bucket start (epoch seconds), [1] checks, [2] failed checks,
     * [3] avg response ms, [4] avg cpu %, [5] avg memory %, [6] avg disk %.
     * Averages ignore null readings; an all-null column gives null.
     */
    default List<Object[]> findBuckets(Long applicationId, Instant since, int bucketSeconds) {
        Map<Long, List<Object[]>> grouped = new TreeMap<>();
        for (Object[] r : findRawRows(applicationId, since, Instant.now().plusSeconds(86400))) {
            long epoch = ((Instant) r[0]).getEpochSecond();
            long bucket = Math.floorDiv(epoch, (long) bucketSeconds) * bucketSeconds;
            grouped.computeIfAbsent(bucket, k -> new ArrayList<>()).add(r);
        }
        List<Object[]> out = new ArrayList<>();
        for (Map.Entry<Long, List<Object[]>> e : grouped.entrySet()) {
            List<Object[]> rows = e.getValue();
            long failed = rows.stream().filter(ApplicationHealthHistoryRepository::isFailed).count();
            out.add(new Object[] {
                e.getKey(), (long) rows.size(), failed,
                avg(rows, 3), avg(rows, 4), avg(rows, 5), avg(rows, 6)
            });
        }
        return out;
    }

    private static Double avg(List<Object[]> rows, int col) {
        return rows.stream().map(r -> r[col]).filter(Objects::nonNull)
            .mapToDouble(v -> ((Number) v).doubleValue()).average().stream().boxed()
            .findFirst().orElse(null);
    }

    /**
     * Uptime bars: one row per non-empty slice inside [rangeStart, rangeEnd).
     * Columns: [0] slice index, [1] checks, [2] failed checks.
     */
    default List<Object[]> findUptimeSlices(Long applicationId, Instant rangeStart,
                                            Instant rangeEnd, long startEpoch, long sliceSeconds) {
        Map<Integer, long[]> slices = new TreeMap<>();
        for (Object[] r : findRawRows(applicationId, rangeStart, rangeEnd)) {
            long epoch = ((Instant) r[0]).getEpochSecond();
            int slice = (int) Math.floorDiv(epoch - startEpoch, sliceSeconds);
            long[] c = slices.computeIfAbsent(slice, k -> new long[2]);
            c[0]++;
            if (isFailed(r)) {
                c[1]++;
            }
        }
        List<Object[]> out = new ArrayList<>();
        slices.forEach((k, c) -> out.add(new Object[] {k, c[0], c[1]}));
        return out;
    }
}
