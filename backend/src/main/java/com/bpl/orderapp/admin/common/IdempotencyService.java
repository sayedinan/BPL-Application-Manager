package com.bpl.orderapp.admin.common;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Stops one request from being carried out twice, for example a start sent again by the browser. The
 * browser sends an {@code Idempotency-Key} with start and stop; a key is accepted once per user and
 * application within 24 hours.
 *
 * <p>Deliberately NOT {@code @Transactional}: after a unique-index violation the transaction cannot be
 * reused, so each repository call runs in its own short transaction. The unique index decides, which
 * also makes two identical requests arriving together safe.
 */
@Service
public class IdempotencyService {

    private static final Duration TTL = Duration.ofHours(24);

    private final IdempotencyKeyRepository repo;

    public IdempotencyService(IdempotencyKeyRepository repo) {
        this.repo = repo;
    }

    /**
     * @param key may be null or blank, and then there is no protection against repeats
     * @throws IdempotencyConflictException if this key was already used
     */
    public void checkAndStore(String key, UUID userId, Long appId) {
        if (key == null || key.isBlank()) {
            return;
        }
        Instant now = Instant.now();
        repo.deleteExpired(now);
        try {
            repo.saveAndFlush(new IdempotencyKey(key, userId, appId, now, now.plus(TTL)));
        } catch (DataIntegrityViolationException e) {
            // Only a real duplicate is a conflict; an FK failure is not.
            if (repo.existsByUserIdAndApplicationIdAndIdempotencyKey(userId, appId, key)) {
                throw new IdempotencyConflictException();
            }
            throw e;
        }
    }
}
