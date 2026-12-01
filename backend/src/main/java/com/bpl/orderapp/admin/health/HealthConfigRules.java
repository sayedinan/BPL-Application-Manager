package com.bpl.orderapp.admin.health;

import java.net.URI;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * The checks on a health configuration that a Sys.Admin sends. Each one returns the cleaned value, or
 * throws a 400 whose text the browser shows. (The check that the saved key may stay with a new address
 * returns nothing: it only throws.)
 */
final class HealthConfigRules {

    private static final int DEFAULT_INTERVAL_SECONDS = 10;
    private static final int MIN_INTERVAL_SECONDS = 3;
    private static final int MAX_INTERVAL_SECONDS = 300;
    private static final int MAX_URL_LENGTH = 2048;
    private static final int MAX_API_KEY_LENGTH = 512;

    private HealthConfigRules() {}

    /**
     * The saved key is write-only. Sending it somewhere new would hand it to
     * whoever runs that address, so another origin needs the key typed again.
     */
    static void requireSameOriginForSavedKey(ApplicationHealthConfig saved, String url) {
        if (saved.getApiKeyEnc() != null && !origin(saved.getUrl()).equals(origin(url))) {
            throw badRequest(
                    "The URL's scheme, host or port changed. Enter the API key again, " + "or remove the saved key.");
        }
    }

    private static String origin(String url) {
        URI uri = URI.create(url);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort() != -1 ? uri.getPort() : (scheme.equals("https") ? 443 : 80);
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
    }

    static String validateUrl(String raw) {
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty() || url.length() > MAX_URL_LENGTH) {
            throw badRequest("url is required (at most " + MAX_URL_LENGTH + " characters)");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw badRequest("url is not a valid URL");
        }
        String scheme = uri.getScheme();
        boolean schemeOk = scheme != null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"));
        if (!schemeOk || uri.getHost() == null) {
            throw badRequest("url must start with http:// or https:// and include a host");
        }
        if (uri.getPort() != -1 && (uri.getPort() < 1 || uri.getPort() > 65535)) {
            throw badRequest("url has an invalid port (use 1 to 65535)");
        }
        if (uri.getUserInfo() != null) {
            throw badRequest("url must not contain a user name or password; use the API key field");
        }
        return url;
    }

    // Accepts the usual openssl style (upper case, with colons) and
    // stores lower-case hex without separators, as the column requires.
    static String validatePin(String raw, String url) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String pin = raw.replace(":", "").replaceAll("\\s", "").toLowerCase(Locale.ROOT);
        if (!pin.matches("[0-9a-f]{64}")) {
            throw badRequest("tlsPinSha256 must be a SHA-256 fingerprint (64 hex characters)");
        }
        if (!url.toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw badRequest("A certificate fingerprint can only be used with an https:// url");
        }
        return pin;
    }

    static int validateInterval(Integer raw) {
        int interval = raw == null ? DEFAULT_INTERVAL_SECONDS : raw;
        if (interval < MIN_INTERVAL_SECONDS || interval > MAX_INTERVAL_SECONDS) {
            throw badRequest(
                    "pollIntervalSeconds must be between " + MIN_INTERVAL_SECONDS + " and " + MAX_INTERVAL_SECONDS);
        }
        return interval;
    }

    // Returns the trimmed key; an empty result means "no key".
    static String validateApiKey(String raw) {
        String key = raw.trim();
        if (key.length() > MAX_API_KEY_LENGTH) {
            throw badRequest("apiKey must be at most " + MAX_API_KEY_LENGTH + " characters");
        }
        for (int i = 0; i < key.length(); i++) {
            if (Character.isISOControl(key.charAt(i))) {
                throw badRequest("apiKey must not contain control characters or line breaks");
            }
        }
        return key;
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
