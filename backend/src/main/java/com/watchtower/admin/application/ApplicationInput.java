package com.watchtower.admin.application;

import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * The checks on what a Sys.Admin sends when saving an application. Each one throws a 400 whose text the
 * browser shows. The order in which the controller calls them decides which mistake is reported first.
 */
final class ApplicationInput {

    /** Matches the column length for application names and SSH usernames. */
    private static final int MAX_NAME_LENGTH = 64;

    private ApplicationInput() {}

    static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }

    static String requireNonBlank(String value, String label) {
        if (!isPresent(value)) {
            throw invalid(label + " is required");
        }
        return value;
    }

    static String requireName(String raw, String label) {
        // Trimmed, so "name" and "  name  " cannot both exist.
        String value = requireNonBlank(raw, label).trim();
        if (value.length() > MAX_NAME_LENGTH || value.chars().anyMatch(Character::isISOControl)) {
            throw invalid(label + " must be at most " + MAX_NAME_LENGTH + " characters, on one line");
        }
        // Names are used in page addresses (/apps/<name>).
        if (value.equals(".") || value.equals("..") || value.chars().anyMatch(c -> "/\\?#%".indexOf(c) >= 0)) {
            throw invalid(label + " must not be . or .. or contain / \\ ? # %");
        }
        return value;
    }

    static String requireSshUsername(String raw) {
        String value = requireName(raw, "SSH username");
        if (value.chars().anyMatch(Character::isWhitespace)) {
            throw invalid("SSH username must not contain spaces");
        }
        return value;
    }

    /** Missing or blank means the default SSH port, 22. */
    static int optionalSshPort(String value) {
        if (!isPresent(value)) {
            return 22;
        }
        String digits = value.trim();
        // At most 5 digits, so a long string cannot overflow the parse.
        if (digits.matches("[0-9]{1,5}")) {
            int port = Integer.parseInt(digits);
            if (port >= 1 && port <= 65535) {
                return port;
            }
        }
        throw invalid("SSH port must be a number from 1 to 65535");
    }

    /** Missing, null or blank means {@code whenMissing}; matching ignores case and surrounding spaces. */
    static ScriptType optionalScriptType(String value, ScriptType whenMissing) {
        if (!isPresent(value)) {
            return whenMissing;
        }
        try {
            return ScriptType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw invalid("Script type must be BASH, POWERSHELL or CMD");
        }
    }

    static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static final int MAX_EMAIL_TEMPLATE_LENGTH = 5_000;
    private static final int MAX_FINGERPRINT_LENGTH = 200;

    static void rejectIfAnyEmailTooLong(String... messages) {
        for (String msg : messages) {
            if (msg != null && msg.length() > MAX_EMAIL_TEMPLATE_LENGTH) {
                throw invalid("Email message templates must be " + MAX_EMAIL_TEMPLATE_LENGTH + " characters or fewer");
            }
        }
    }

    static void requireFingerprintShape(String fingerprint) {
        if (fingerprint != null
                && (fingerprint.length() > MAX_FINGERPRINT_LENGTH
                        || fingerprint.chars().anyMatch(Character::isISOControl))) {
            throw invalid("SSH host key fingerprint is not valid");
        }
    }

    static void rejectIfAnySmsTooLong(String... smsMessages) {
        for (String msg : smsMessages) {
            if (msg != null && msg.length() > 160) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "SMS message templates must be 160 characters or fewer");
            }
        }
    }
}
