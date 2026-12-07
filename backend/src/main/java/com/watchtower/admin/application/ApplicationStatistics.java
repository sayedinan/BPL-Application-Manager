package com.watchtower.admin.application;

import com.watchtower.admin.audit.AuditLogReader;
import com.watchtower.admin.common.NotFoundException;
import com.watchtower.admin.status.ApplicationStatusStreak;
import com.watchtower.admin.status.ApplicationStatusStreakRepository;
import com.watchtower.admin.status.ApplicationStatusTransition;
import com.watchtower.admin.status.ApplicationStatusTransitionRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/** How long an application has been online and offline, and when it last changed. */
@Component
final class ApplicationStatistics {

    private static final int RECENT_CHANGES = 10;

    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusStreakRepository streakRepository;
    private final ApplicationStatusTransitionRepository transitionRepository;
    private final AuditLogReader auditLogReader;

    ApplicationStatistics(
            ApplicationRepository applicationRepository,
            ApplicationStatusStreakRepository streakRepository,
            ApplicationStatusTransitionRepository transitionRepository,
            AuditLogReader auditLogReader) {
        this.applicationRepository = applicationRepository;
        this.streakRepository = streakRepository;
        this.transitionRepository = transitionRepository;
        this.auditLogReader = auditLogReader;
    }

    /** @throws NotFoundException if there is no such application */
    Map<String, Object> of(Long id) {
        Instant createdAt = applicationRepository.findCreatedAtById(id).orElseThrow(NotFoundException::new);

        // Walk every recorded change in order and add up the time spent in each state. An application is
        // offline from the moment it is created until its first change.
        long uptimeSeconds = 0;
        long downtimeSeconds = 0;
        Instant since = createdAt;
        boolean online = false;
        for (ApplicationStatusTransition change :
                transitionRepository.findByApplicationIdOrderByTransitionedAtAsc(id)) {
            long seconds = change.getTransitionedAt().getEpochSecond() - since.getEpochSecond();
            if (online) {
                uptimeSeconds += seconds;
            } else {
                downtimeSeconds += seconds;
            }
            since = change.getTransitionedAt();
            online = change.isOnline();
        }
        long secondsSinceLastChange = Instant.now().getEpochSecond() - since.getEpochSecond();
        if (online) {
            uptimeSeconds += secondsSinceLastChange;
        } else {
            downtimeSeconds += secondsSinceLastChange;
        }

        Optional<ApplicationStatusStreak> streak = streakRepository.findById(id);
        Optional<Instant> lastRan = auditLogReader.lastStartedAt(id);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("createdAt", createdAt.toString());
        body.put("totalUptimeSeconds", uptimeSeconds);
        body.put("totalDowntimeSeconds", downtimeSeconds);
        body.put(
                "currentlyOnline", streak.map(ApplicationStatusStreak::isOnline).orElse(false));
        body.put(
                "currentStreakStartedAt",
                streak.map(s -> s.getStreakStartedAt().toString()).orElse(null));
        body.put("lastRanAt", lastRan.map(Instant::toString).orElse(null));
        body.put("lastWentOnlineAt", lastChangeAt(id, true));
        body.put("lastWentOfflineAt", lastChangeAt(id, false));
        body.put("recentTransitions", recentChanges(id));
        return body;
    }

    private String lastChangeAt(Long id, boolean online) {
        return transitionRepository
                .findFirstByApplicationIdAndOnlineOrderByTransitionedAtDesc(id, online)
                .map(change -> change.getTransitionedAt().toString())
                .orElse(null);
    }

    private List<Map<String, Object>> recentChanges(Long id) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ApplicationStatusTransition change : transitionRepository.findByApplicationIdOrderByTransitionedAtDesc(
                id, PageRequest.of(0, RECENT_CHANGES))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("online", change.isOnline());
            row.put("at", change.getTransitionedAt().toString());
            rows.add(row);
        }
        return rows;
    }
}
