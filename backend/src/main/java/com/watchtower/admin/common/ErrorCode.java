package com.watchtower.admin.common;

/**
 * The {@code code} values of error responses (SPEC section 4.2 lists most of them). The browser
 * compares these strings, so never change an existing value. Some are used by controllers and not by
 * {@link GlobalExceptionHandler}.
 */
public final class ErrorCode {

    private ErrorCode() {}

    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String ACCESS_DENIED = "ACCESS_DENIED";
    public static final String VALIDATION_FAILED = "VALIDATION_FAILED";
    public static final String SHELLCHECK_FAILED = "SHELLCHECK_FAILED";
    public static final String POWERSHELL_SYNTAX_FAILED = "POWERSHELL_SYNTAX_FAILED";
    public static final String APPLICATION_ALREADY_RUNNING = "APPLICATION_ALREADY_RUNNING";
    public static final String SSH_CONNECTION_FAILED = "SSH_CONNECTION_FAILED";
    public static final String SSH_AUTH_FAILED = "SSH_AUTH_FAILED";
    public static final String SSH_COMMAND_FAILED = "SSH_COMMAND_FAILED";
    public static final String SELF_DELETE_FORBIDDEN = "SELF_DELETE_FORBIDDEN";
    public static final String DUPLICATE_NAME = "DUPLICATE_NAME";
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";
    // docs/ARCHITECTURE.md: the start/stop SSH command itself succeeded,
    // but the status poller never confirmed the expected online/offline
    // flip within the timeout window. Distinct from SSH_COMMAND_FAILED
    // (which means the remote command errored) and SSH_CONNECTION_FAILED/
    // SSH_AUTH_FAILED (which mean we couldn't even reach/authenticate).
    public static final String STATUS_CONFIRMATION_TIMEOUT = "STATUS_CONFIRMATION_TIMEOUT";
    // SQLite allows one writer. A request that waited out busy_timeout for the
    // write lock gets 503 so the UI can say "busy, retry" instead of a 500.
    public static final String DATABASE_BUSY = "DATABASE_BUSY";
    // Too many requests or password attempts; the response carries Retry-After.
    public static final String RATE_LIMITED = "RATE_LIMITED";
    public static final String APPLICATION_BUSY = "APPLICATION_BUSY";
    public static final String LAST_SYS_ADMIN = "LAST_SYS_ADMIN";
    public static final String DATA_CONFLICT = "DATA_CONFLICT";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    public static final String NOT_FOUND = "NOT_FOUND";
    // Password reset link that is unknown, used or expired; and a new password that fails the policy.
    public static final String INVALID_RESET_TOKEN = "INVALID_RESET_TOKEN";
    public static final String WEAK_PASSWORD = "WEAK_PASSWORD";
}
