package com.watchtower.admin.common;

import com.watchtower.admin.accountDeletion.SelfDeleteForbiddenException;
import com.watchtower.admin.application.ApplicationBusyException;
import com.watchtower.admin.application.PowerShellSyntaxCheck;
import com.watchtower.admin.application.ShellCheckValidator;
import com.watchtower.admin.auth.reset.InvalidResetTokenException;
import com.watchtower.admin.auth.reset.WeakPasswordException;
import com.watchtower.admin.ratelimit.TooManyRequestsException;
import com.watchtower.admin.status.StatusConfirmationTimeoutException;
import com.watchtower.admin.user.LastSysAdminException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Turns exceptions into error responses, so every error has the same shape (RFC 7807 problem detail,
 * SPEC section 4.1): {@code type}, {@code title}, {@code status}, {@code detail} and {@code code}.
 *
 * <p>The browser decides what to do from {@code code}; {@code detail} is shown to people, so it must
 * never contain secrets or internal error text. To add an error: add its code to {@link ErrorCode},
 * add a handler here, and add its line to {@code ErrorResponseContractTest}.
 *
 * <p>A few filters run before this class can: they write the same shape themselves (rate limit, CSRF
 * header and forced password change). Some answers differ: a request without a session gets a 401 with
 * an empty body (set in {@code SecurityConfig}); {@code ApplicationController} answers an edit of an
 * online application with an empty 403 and a delete with an empty 409; and some SSH failures there
 * answer with their own body.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static final String ERROR_TYPE_BASE = "https://errors.watchtower.app/";

    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<ProblemDetail> handleTooManyRequests(TooManyRequestsException ex) {
        return problemResponse(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", Long.toString(ex.retryAfterSeconds()))
                .body(describe(
                        HttpStatus.TOO_MANY_REQUESTS,
                        ErrorCode.RATE_LIMITED,
                        "Too many attempts. Please wait a few minutes and try again."));
    }

    @ExceptionHandler(ApplicationBusyException.class)
    public ResponseEntity<ProblemDetail> handleApplicationBusy(ApplicationBusyException ex) {
        return problem(
                HttpStatus.CONFLICT,
                ErrorCode.APPLICATION_BUSY,
                "Another action is already running for this application. Try again when it finishes.");
    }

    @ExceptionHandler(LastSysAdminException.class)
    public ResponseEntity<ProblemDetail> handleLastSysAdmin(LastSysAdminException ex) {
        return problem(HttpStatus.CONFLICT, ErrorCode.LAST_SYS_ADMIN, "At least one Sys.Admin must remain.");
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ProblemDetail> handleInvalidCredentials(InvalidCredentialsException ex) {
        // Deliberately does not say whether the username or the password was wrong.
        return problem(HttpStatus.UNAUTHORIZED, ErrorCode.INVALID_CREDENTIALS, "Invalid credentials");
    }

    @ExceptionHandler(InvalidResetTokenException.class)
    public ResponseEntity<ProblemDetail> handleInvalidResetToken(InvalidResetTokenException ex) {
        // The message is a fixed sentence, written for people.
        return problem(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_RESET_TOKEN, ex.getMessage());
    }

    @ExceptionHandler(WeakPasswordException.class)
    public ResponseEntity<ProblemDetail> handleWeakPassword(WeakPasswordException ex) {
        // The message says which rule failed and never holds the password.
        return problem(HttpStatus.BAD_REQUEST, ErrorCode.WEAK_PASSWORD, ex.getMessage());
    }

    @ExceptionHandler(StatusConfirmationTimeoutException.class)
    public ResponseEntity<ProblemDetail> handleStatusConfirmationTimeout(StatusConfirmationTimeoutException ex) {
        // 504, not 502: the script succeeded, but the new state was not confirmed in time.
        return problem(
                HttpStatus.GATEWAY_TIMEOUT,
                ErrorCode.STATUS_CONFIRMATION_TIMEOUT,
                "Timed out waiting for the application's status to confirm the requested change");
    }

    @ExceptionHandler(SelfDeleteForbiddenException.class)
    public ResponseEntity<ProblemDetail> handleSelfDeleteForbidden(SelfDeleteForbiddenException ex) {
        // The exception message holds account IDs, so it is not sent to the browser.
        return problem(HttpStatus.FORBIDDEN, ErrorCode.SELF_DELETE_FORBIDDEN, "Self-deletion is forbidden");
    }

    @ExceptionHandler(DuplicateNameException.class)
    public ResponseEntity<ProblemDetail> handleDuplicateName(DuplicateNameException ex) {
        return problem(HttpStatus.CONFLICT, ErrorCode.DUPLICATE_NAME, ex.getMessage());
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<ProblemDetail> handleIdempotencyConflict(IdempotencyConflictException ex) {
        return problem(HttpStatus.CONFLICT, ErrorCode.IDEMPOTENCY_CONFLICT, "This request was already submitted");
    }

    @ExceptionHandler(AccessDeniedAppException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedAppException ex) {
        return problem(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED, "You do not have access to this resource");
    }

    // Thrown by method security (@PreAuthorize) when a role check fails.
    // Without this handler the catch-all below would turn it into a 500.
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleMethodSecurityDenied(
            org.springframework.security.access.AccessDeniedException ex) {
        return problem(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED, "You do not have access to this resource");
    }

    // The "Admin ceiling" (SPEC §1): an ADMIN tried to create or promote an
    // Admin, or to edit, delete or reset the password of a SYS_ADMIN. It is
    // used for all of those, so the message stays generic. Without this
    // handler the catch-all below turned it into a 500.
    @ExceptionHandler(AdminCeilingException.class)
    public ResponseEntity<ProblemDetail> handleAdminCeiling(AdminCeilingException ex) {
        return problem(
                HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED, "Your role does not allow this action on that account");
    }

    // A lookup by id that matches no row (queryForMap / queryForObject) means
    // the thing doesn't exist, e.g. an application deleted while someone still
    // had its page open. Same 404 as NotFoundException; without this it fell
    // through to the catch-all and became a 500.
    @ExceptionHandler(EmptyResultDataAccessException.class)
    public ResponseEntity<ProblemDetail> handleEmptyResult(EmptyResultDataAccessException ex) {
        return handleNotFound(new NotFoundException());
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ProblemDetail> handleNotFound(NotFoundException ex) {
        // Always the same generic message, so the answer does not reveal which IDs exist.
        return problem(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Resource not found");
    }

    // No controller or static file matches the path. Without this it reached the
    // catch-all and became a 500.
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleUnknownPath(NoResourceFoundException ex) {
        return handleNotFound(new NotFoundException());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex) {
        // Field names and their messages are safe to send. Never log the request body here.
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getBindingResult()
                .getFieldErrors()
                .forEach(fe -> fieldErrors.put(
                        fe.getField(), fe.getDefaultMessage() == null ? "invalid" : fe.getDefaultMessage()));
        return withDetails(
                problem(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Request body validation failed"),
                fieldErrors);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleUnreadableBody(HttpMessageNotReadableException ex) {
        // Generic on purpose: parser messages would reveal how the server reads requests.
        return problem(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Request body could not be parsed");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ProblemDetail> handleResponseStatus(ResponseStatusException ex) {
        // Thrown for errors that have no exception class of their own. The reason becomes the message.
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        if (status == HttpStatus.BAD_REQUEST) {
            return problem(
                    status, ErrorCode.VALIDATION_FAILED, ex.getReason() == null ? "Request rejected" : ex.getReason());
        }
        // A server error must not send its reason. Other statuses keep their own status.
        if (status.is5xxServerError()) {
            return handleAny(ex);
        }
        return problem(status, status.name(), ex.getReason() == null ? status.getReasonPhrase() : ex.getReason());
    }

    @ExceptionHandler(ShellCheckValidator.ShellCheckFailedException.class)
    public ResponseEntity<ProblemDetail> handleShellCheckFailed(ShellCheckValidator.ShellCheckFailedException ex) {
        return withDetails(
                problem(HttpStatus.BAD_REQUEST, ErrorCode.SHELLCHECK_FAILED, "Script failed ShellCheck validation"),
                ex.getFindings());
    }

    @ExceptionHandler(PowerShellSyntaxCheck.SyntaxErrorException.class)
    public ResponseEntity<ProblemDetail> handlePowerShellSyntaxFailed(PowerShellSyntaxCheck.SyntaxErrorException ex) {
        return withDetails(
                problem(HttpStatus.BAD_REQUEST, ErrorCode.POWERSHELL_SYNTAX_FAILED, ex.getMessage()), ex.getFindings());
    }

    @ExceptionHandler({
        HttpRequestMethodNotSupportedException.class,
        HttpMediaTypeNotSupportedException.class,
        MissingServletRequestParameterException.class,
        MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ProblemDetail> handleStandardMvc(Exception ex) {
        HttpStatus status;
        String detail;
        if (ex instanceof HttpRequestMethodNotSupportedException) {
            status = HttpStatus.METHOD_NOT_ALLOWED;
            detail = "Method not allowed";
        } else if (ex instanceof HttpMediaTypeNotSupportedException) {
            status = HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            detail = "Unsupported media type";
        } else {
            status = HttpStatus.BAD_REQUEST;
            detail = "Invalid request parameter";
        }
        return problem(status, status == HttpStatus.BAD_REQUEST ? ErrorCode.VALIDATION_FAILED : status.name(), detail);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetail> handleIntegrity(DataIntegrityViolationException ex) {
        log.warn("Data integrity violation", ex);
        return problem(HttpStatus.CONFLICT, ErrorCode.DATA_CONFLICT, "This change conflicts with existing data.");
    }

    // More specific than the catch-all below, but DataIntegrityViolationException
    // (a DataAccessException subtype) still goes to its own handler above.
    @ExceptionHandler({
        DataAccessException.class,
        TransactionException.class,
        jakarta.persistence.PersistenceException.class
    })
    public ResponseEntity<ProblemDetail> handleDataAccess(Exception ex) {
        if (SqliteLock.isLockTimeout(ex)) {
            log.warn("Database busy (write lock timeout): {}", ex.toString());
            return problemResponse(HttpStatus.SERVICE_UNAVAILABLE)
                    .header("Retry-After", "1")
                    .body(describe(
                            HttpStatus.SERVICE_UNAVAILABLE,
                            ErrorCode.DATABASE_BUSY,
                            "The service is busy. Please retry in a moment."));
        }
        return handleAny(ex);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleAny(Exception ex) {
        // The last resort: the full error goes to the server log, and nothing of it to the browser.
        log.error("Unhandled exception", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR, "An internal error occurred");
    }

    private ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, String detail) {
        return problemResponse(status).body(describe(status, code, detail));
    }

    private static ResponseEntity.BodyBuilder problemResponse(HttpStatus status) {
        // The header is set as a string: contentType(MediaType) raises an IDE null-safety warning.
        return ResponseEntity.status(status.value())
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    }

    private static ProblemDetail describe(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatus(status.value());
        problem.setDetail(detail);
        problem.setType(Objects.requireNonNull(URI.create(ERROR_TYPE_BASE + code)));
        problem.setTitle(humanize(code));
        problem.setProperty("code", code);
        return problem;
    }

    private static ResponseEntity<ProblemDetail> withDetails(ResponseEntity<ProblemDetail> response, Object details) {
        Objects.requireNonNull(response.getBody()).setProperty("details", details);
        return response;
    }

    private static String humanize(String code) {
        // "INVALID_CREDENTIALS" becomes "Invalid Credentials".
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
