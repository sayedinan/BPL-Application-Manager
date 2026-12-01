package com.bpl.orderapp.admin.maintenance;

import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * What makes a requested maintenance window acceptable.
 *
 * <p>The current time is passed in, so every limit can be tested exactly.
 */
final class MaintenanceWindowRules {

    private static final int MIN_MINUTES = 5;
    private static final int MAX_MINUTES = 24 * 60;
    private static final int MAX_DAYS_AHEAD = 30;
    private static final int MAX_NOTE_LENGTH = 200; // matches the database column

    /**
     * How far in the past a start may be. The browser fills in "now" before the person presses save,
     * and its clock may differ a little from the server's.
     */
    private static final Duration START_GRACE = Duration.ofMinutes(5);

    private MaintenanceWindowRules() {}

    /**
     * Checks a request and returns the window to store.
     *
     * @param startsAt {@code null} means now; a start within the last 5 minutes is also moved to now
     * @param endsAt required
     * @param note optional; surrounding spaces are removed and a blank note becomes {@code null}
     * @throws ResponseStatusException with status 400 and a message for the user, for the first rule
     *     that fails: the times are checked before the note
     */
    static MaintenanceWindow resolve(Instant startsAt, Instant endsAt, String note, Instant now) {
        if (endsAt == null) {
            throw badRequest("endsAt is required");
        }
        Instant start = resolveStart(startsAt, now);
        requireAllowedDuration(start, endsAt);
        return new MaintenanceWindow(start, endsAt, cleanNote(note));
    }

    private static Instant resolveStart(Instant requested, Instant now) {
        if (requested == null) {
            return now;
        }
        if (requested.isBefore(now.minus(START_GRACE))) {
            throw badRequest("startsAt must not be in the past");
        }
        if (requested.isAfter(now.plus(Duration.ofDays(MAX_DAYS_AHEAD)))) {
            throw badRequest("startsAt must be within " + MAX_DAYS_AHEAD + " days");
        }
        return requested.isBefore(now) ? now : requested;
    }

    private static void requireAllowedDuration(Instant startsAt, Instant endsAt) {
        // toMinutes() drops leftover seconds, so 24 hours and 59 seconds is still accepted.
        long minutes = Duration.between(startsAt, endsAt).toMinutes();
        if (!endsAt.isAfter(startsAt) || minutes < MIN_MINUTES || minutes > MAX_MINUTES) {
            throw badRequest("The window must last between " + MIN_MINUTES + " minutes and " + (MAX_MINUTES / 60)
                    + " hours, and end after it starts");
        }
    }

    private static String cleanNote(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String note = raw.trim();
        if (note.length() > MAX_NOTE_LENGTH) {
            throw badRequest("note must be at most " + MAX_NOTE_LENGTH + " characters");
        }
        // Line breaks and other control characters could forge extra lines in logs and messages.
        if (note.chars().anyMatch(Character::isISOControl)) {
            throw badRequest("note must not contain control characters or line breaks");
        }
        return note;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
