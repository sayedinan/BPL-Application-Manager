package com.bpl.orderapp.admin.common;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/**
 * Maps exceptions to RFC 7807 {@link ProblemDetail} responses per
 * SPEC §4.1. Every error response carries:
 * <ul>
 *   <li>{@code type} — a URI in our error namespace</li>
 *   <li>{@code title} — short human-readable name</li>
 *   <li>{@code status} — HTTP status code (matches the response status)</li>
 *   <li>{@code detail} — message safe to show the user (no secrets, no stack traces)</li>
 *   <li>{@code instance} — the request path that produced the error</li>
 *   <li>{@code code} — machine-readable code from SPEC §4.2's locked list</li>
 * </ul>
 *
 * <p>Error code constants live in {@code ErrorCode}. Adding a new
 * code requires: (1) adding it to the {@code ErrorCode} constants,
 * (2) adding the corresponding case here if it's a server-raised
 * error, and (3) adding it to the spec's error code table.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static final String ERROR_TYPE_BASE = "https://errors.bpl-orderapp.com/";

    @ExceptionHandler(com.bpl.orderapp.admin.ratelimit.TooManyRequestsException.class)
    public ResponseEntity<ProblemDetail> handleTooManyRequests(
            com.bpl.orderapp.admin.ratelimit.TooManyRequestsException ex) {
        ProblemDetail pd = baseProblem(
                ErrorCode.RATE_LIMITED,
                HttpStatus.TOO_MANY_REQUESTS,
                "Too many attempts. Please wait a few minutes and try again.");
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", Long.toString(ex.retryAfterSeconds()))
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(com.bpl.orderapp.admin.application.ApplicationBusyException.class)
    public ResponseEntity<ProblemDetail> handleApplicationBusy(
            com.bpl.orderapp.admin.application.ApplicationBusyException ex) {
        return conflict(
                "APPLICATION_BUSY",
                "Another action is already running for this application. Try again when it finishes.");
    }

    @ExceptionHandler(com.bpl.orderapp.admin.user.LastSysAdminException.class)
    public ResponseEntity<ProblemDetail> handleLastSysAdmin(com.bpl.orderapp.admin.user.LastSysAdminException ex) {
        return conflict("LAST_SYS_ADMIN", "At least one Sys.Admin must remain.");
    }

    private ResponseEntity<ProblemDetail> conflict(String code, String detail) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(baseProblem(code, HttpStatus.CONFLICT, detail));
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ProblemDetail> handleInvalidCredentials(InvalidCredentialsException ex) {
        // The detail message is generic by design — never reveal
        // which side of the credential check (username vs password)
        // failed.
        ProblemDetail pd = baseProblem(ErrorCode.INVALID_CREDENTIALS, HttpStatus.UNAUTHORIZED, "Invalid credentials");
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(com.bpl.orderapp.admin.status.StatusConfirmationTimeoutException.class)
    public ResponseEntity<ProblemDetail> handleStatusConfirmationTimeout(
            com.bpl.orderapp.admin.status.StatusConfirmationTimeoutException ex) {
        // 504, not 502 — the SSH command succeeded; the remote state
        // just never confirmed within the window (STATUS-REDESIGN.md §3).
        ProblemDetail pd = baseProblem(
                ErrorCode.STATUS_CONFIRMATION_TIMEOUT,
                HttpStatus.GATEWAY_TIMEOUT,
                "Timed out waiting for the application's status to confirm the requested change");
        return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(com.bpl.orderapp.admin.accountDeletion.SelfDeleteForbiddenException.class)
    public ResponseEntity<ProblemDetail> handleSelfDeleteForbidden(
            com.bpl.orderapp.admin.accountDeletion.SelfDeleteForbiddenException ex) {
        // SPEC §4.2 maps SELF_DELETE_FORBIDDEN to 403. The
        // exception's message is intentionally generic in the
        // response — the controller can log the more detailed
        // message server-side, but the wire response should not
        // echo caller/target ids (those are not security
        // hazards in this case, but keeping the response
        // uniform with the other error envelopes is cleaner).
        ProblemDetail pd =
                baseProblem(ErrorCode.SELF_DELETE_FORBIDDEN, HttpStatus.FORBIDDEN, "Self-deletion is forbidden");
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(DuplicateNameException.class)
    public ResponseEntity<ProblemDetail> handleDuplicateName(DuplicateNameException ex) {
        ProblemDetail pd = baseProblem(ErrorCode.DUPLICATE_NAME, HttpStatus.CONFLICT, ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<ProblemDetail> handleIdempotencyConflict(IdempotencyConflictException ex) {
        ProblemDetail pd =
                baseProblem(ErrorCode.IDEMPOTENCY_CONFLICT, HttpStatus.CONFLICT, "This request was already submitted");
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(AccessDeniedAppException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedAppException ex) {
        ProblemDetail pd =
                baseProblem(ErrorCode.ACCESS_DENIED, HttpStatus.FORBIDDEN, "You do not have access to this resource");
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    // Thrown by method security (@PreAuthorize) when a role check fails.
    // Without this handler the catch-all below would turn it into a 500.
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleMethodSecurityDenied(
            org.springframework.security.access.AccessDeniedException ex) {
        ProblemDetail pd =
                baseProblem(ErrorCode.ACCESS_DENIED, HttpStatus.FORBIDDEN, "You do not have access to this resource");
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    // The "Admin ceiling" (SPEC §1): an ADMIN tried to create or promote an
    // Admin, or to edit, delete or reset the password of a SYS_ADMIN. It is
    // used for all of those, so the message stays generic. Without this
    // handler the catch-all below turned it into a 500.
    @ExceptionHandler(AdminCeilingException.class)
    public ResponseEntity<ProblemDetail> handleAdminCeiling(AdminCeilingException ex) {
        ProblemDetail pd = baseProblem(
                ErrorCode.ACCESS_DENIED, HttpStatus.FORBIDDEN, "Your role does not allow this action on that account");
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    // A lookup by id that matches no row (queryForMap / queryForObject) means
    // the thing doesn't exist, e.g. an application deleted while someone still
    // had its page open. Same 404 as NotFoundException; without this it fell
    // through to the catch-all and became a 500.
    @ExceptionHandler(org.springframework.dao.EmptyResultDataAccessException.class)
    public ResponseEntity<ProblemDetail> handleEmptyResult(org.springframework.dao.EmptyResultDataAccessException ex) {
        return handleNotFound(new NotFoundException());
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ProblemDetail> handleNotFound(NotFoundException ex) {
        // 404 with a generic message. Used for "user not found"
        // and "user soft-deleted" — the same response shape keeps
        // the soft-delete-vs-never-existed distinction out of the
        // response, which would let an attacker probe which user
        // ids are valid.
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Resource not found");
        pd.setType(URI.create(ERROR_TYPE_BASE + "NOT_FOUND"));
        pd.setTitle("Not Found");
        pd.setProperty("code", "NOT_FOUND");
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    // No controller or static file matches the path. Without this it reached the
    // catch-all and became a 500.
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleUnknownPath(
            org.springframework.web.servlet.resource.NoResourceFoundException ex) {
        return handleNotFound(new NotFoundException());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex) {
        // Map Bean Validation failures to a 400 with the field-level
        // errors in the `details` extension. Field names + messages
        // are safe to surface; never log the request body here.
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getBindingResult()
                .getFieldErrors()
                .forEach(fe -> fieldErrors.put(
                        fe.getField(), fe.getDefaultMessage() == null ? "invalid" : fe.getDefaultMessage()));
        ProblemDetail pd =
                baseProblem(ErrorCode.VALIDATION_FAILED, HttpStatus.BAD_REQUEST, "Request body validation failed");
        pd.setProperty("details", fieldErrors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleUnreadableBody(HttpMessageNotReadableException ex) {
        // Malformed JSON, missing body, type-mismatched field. All
        // surface as 400 VALIDATION_FAILED — the message is
        // deliberately generic so we don't echo Jackson internals
        // or hints about the request shape.
        ProblemDetail pd =
                baseProblem(ErrorCode.VALIDATION_FAILED, HttpStatus.BAD_REQUEST, "Request body could not be parsed");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ProblemDetail> handleResponseStatus(ResponseStatusException ex) {
        // Controllers raise this for semantic 4xx errors that don't
        // fit a more specific exception type. The status comes from
        // the exception; the reason text becomes the detail. We
        // map 400 to VALIDATION_FAILED (the common case) and
        // everything else to its respective status code without a
        // specific code (callers can read the HTTP status).
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        if (status == HttpStatus.BAD_REQUEST) {
            ProblemDetail pd = baseProblem(
                    ErrorCode.VALIDATION_FAILED, status, ex.getReason() == null ? "Request rejected" : ex.getReason());
            return ResponseEntity.status(status)
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(pd);
        }
        // Other statuses (e.g. 409, 404) keep their own status instead of
        // collapsing to 500.
        if (status.is5xxServerError()) {
            return handleAny(ex);
        }
        ProblemDetail pd =
                baseProblem(status.name(), status, ex.getReason() == null ? status.getReasonPhrase() : ex.getReason());
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(com.bpl.orderapp.admin.application.ShellCheckValidator.ShellCheckFailedException.class)
    public ResponseEntity<ProblemDetail> handleShellCheckFailed(
            com.bpl.orderapp.admin.application.ShellCheckValidator.ShellCheckFailedException ex) {
        ProblemDetail pd =
                baseProblem(ErrorCode.SHELLCHECK_FAILED, HttpStatus.BAD_REQUEST, "Script failed ShellCheck validation");
        pd.setProperty("details", ex.getFindings());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler({
        org.springframework.web.HttpRequestMethodNotSupportedException.class,
        org.springframework.web.HttpMediaTypeNotSupportedException.class,
        org.springframework.web.bind.MissingServletRequestParameterException.class,
        org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ProblemDetail> handleStandardMvc(Exception ex) {
        HttpStatus status;
        String detail;
        if (ex instanceof org.springframework.web.HttpRequestMethodNotSupportedException) {
            status = HttpStatus.METHOD_NOT_ALLOWED;
            detail = "Method not allowed";
        } else if (ex instanceof org.springframework.web.HttpMediaTypeNotSupportedException) {
            status = HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            detail = "Unsupported media type";
        } else {
            status = HttpStatus.BAD_REQUEST;
            detail = "Invalid request parameter";
        }
        ProblemDetail pd = baseProblem(
                status == HttpStatus.BAD_REQUEST ? ErrorCode.VALIDATION_FAILED : status.name(), status, detail);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetail> handleIntegrity(DataIntegrityViolationException ex) {
        log.warn("Data integrity violation", ex);
        ProblemDetail pd =
                baseProblem("DATA_CONFLICT", HttpStatus.CONFLICT, "This change conflicts with existing data.");
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    // More specific than the catch-all below, but DataIntegrityViolationException
    // (a DataAccessException subtype) still goes to its own handler above.
    @ExceptionHandler({
        org.springframework.dao.DataAccessException.class,
        org.springframework.transaction.TransactionException.class,
        jakarta.persistence.PersistenceException.class
    })
    public ResponseEntity<ProblemDetail> handleDataAccess(Exception ex) {
        if (SqliteLock.isLockTimeout(ex)) {
            log.warn("Database busy (write lock timeout): {}", ex.toString());
            ProblemDetail pd = baseProblem(
                    ErrorCode.DATABASE_BUSY,
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "The service is busy. Please retry in a moment.");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header("Retry-After", "1")
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(pd);
        }
        return handleAny(ex);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleAny(Exception ex) {
        // Last-resort handler. Logs the full stack trace server-side
        // (this is fine — log aggregation is the operator's
        // responsibility) but the response body carries no detail
        // that could leak internals.
        log.error("Unhandled exception", ex);
        ProblemDetail pd =
                baseProblem("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR, "An internal error occurred");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    private ProblemDetail baseProblem(String code, HttpStatus status, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(URI.create(ERROR_TYPE_BASE + code));
        pd.setTitle(humanize(code));
        pd.setProperty("code", code);
        return pd;
    }

    private static String humanize(String code) {
        // "INVALID_CREDENTIALS" -> "Invalid Credentials"
        StringBuilder sb = new StringBuilder(code.length());
        boolean upper = true;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '_') {
                sb.append(' ');
                upper = true;
            } else if (upper) {
                sb.append(c);
                upper = false;
            } else {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }
}
