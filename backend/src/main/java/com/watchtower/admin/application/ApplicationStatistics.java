package com.watchtower.admin.application;

import com.watchtower.admin.audit.AuditLogReader;
import com.watchtower.admin.common.NotFoundException;
import com.watchtower.admin.status.ApplicationStatusStreak;
import com.watchtower.admin.status.ApplicationStatusStreakRepository;
import com.watchtower.admin.status.ApplicationStatusTransition;
import com.watchtower.admin.status.ApplicationStatusTransitionRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
    ApplicationResponses.Stats of(Long id) {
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

        return new ApplicationResponses.Stats(
                createdAt.toString(),
                uptimeSeconds,
                downtimeSeconds,
                streak.map(ApplicationStatusStreak::isOnline).orElse(false),
                streak.map(s -> s.getStreakStartedAt().toString()).orElse(null),
                lastRan.map(Instant::toString).orElse(null),
                lastChangeAt(id, true),
                lastChangeAt(id, false),
                recentChanges(id));
    }

    private String lastChangeAt(Long id, boolean online) {
        return transitionRepository
                .findFirstByApplicationIdAndOnlineOrderByTransitionedAtDesc(id, online)
                .map(change -> change.getTransitionedAt().toString())
                .orElse(null);
    }

    private List<ApplicationResponses.Transition> recentChanges(Long id) {
        List<ApplicationResponses.Transition> rows = new ArrayList<>();
        for (ApplicationStatusTransition change : transitionRepository.findByApplicationIdOrderByTransitionedAtDesc(
                id, PageRequest.of(0, RECENT_CHANGES))) {
            rows.add(new ApplicationResponses.Transition(
                    change.isOnline(), change.getTransitionedAt().toString()));
        }
        return rows;
    }
}
