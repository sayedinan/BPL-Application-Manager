package com.watchtower.admin.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.watchtower.admin.accountDeletion.SelfDeleteForbiddenException;
import com.watchtower.admin.application.ApplicationBusyException;
import com.watchtower.admin.application.PowerShellSyntaxCheck;
import com.watchtower.admin.application.ShellCheckValidator;
import com.watchtower.admin.ratelimit.TooManyRequestsException;
import com.watchtower.admin.status.StatusConfirmationTimeoutException;
import com.watchtower.admin.user.LastSysAdminException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Every error the API can answer with. The browser reads {@code code} and {@code detail}, so a change
 * here is a change users see. Each expected line is: status, headers, type, title, detail, extras.
 */
class ErrorResponseContractTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    private static String describe(ResponseEntity<ProblemDetail> response) {
        ProblemDetail problem = response.getBody();
        HttpHeaders headers = response.getHeaders();
        Map<String, String> sentHeaders = new TreeMap<>(headers.toSingleValueMap());
        assertThat(problem.getStatus()).isEqualTo(response.getStatusCode().value());
        assertThat(problem.getInstance()).isNull();
        return String.join(
                " | ",
                String.valueOf(response.getStatusCode().value()),
                sentHeaders.toString(),
                String.valueOf(problem.getType()),
                problem.getTitle(),
                problem.getDetail(),
                String.valueOf(problem.getProperties()));
    }

    private static String expected(int status, String code, String title, String detail) {
        return status + " | {Content-Type=application/problem+json} | https://errors.watchtower.app/" + code + " | "
                + title + " | " + detail + " | {code=" + code + "}";
    }

    @Test
    void tooManyAttemptsSaysHowLongToWait() {
        assertThat(describe(handler.handleTooManyRequests(new TooManyRequestsException(7))))
                .isEqualTo("429 | {Content-Type=application/problem+json, Retry-After=7} | "
                        + "https://errors.watchtower.app/RATE_LIMITED | Rate Limited | "
                        + "Too many attempts. Please wait a few minutes and try again. | {code=RATE_LIMITED}");
    }

    @Test
    void conflicts() {
        assertThat(describe(handler.handleApplicationBusy(new ApplicationBusyException())))
                .isEqualTo(expected(
                        409,
                        "APPLICATION_BUSY",
                        "Application Busy",
                        "Another action is already running for this application. Try again when it finishes."));
        assertThat(describe(handler.handleLastSysAdmin(new LastSysAdminException())))
                .isEqualTo(expected(409, "LAST_SYS_ADMIN", "Last Sys Admin", "At least one Sys.Admin must remain."));
        assertThat(describe(handler.handleDuplicateName(new DuplicateNameException("alice"))))
                .isEqualTo(expected(409, "DUPLICATE_NAME", "Duplicate Name", "Username already exists: alice"));
        assertThat(describe(handler.handleIdempotencyConflict(new IdempotencyConflictException())))
                .isEqualTo(expected(
                        409, "IDEMPOTENCY_CONFLICT", "Idempotency Conflict", "This request was already submitted"));
        assertThat(describe(handler.handleIntegrity(new DataIntegrityViolationException("secret internals"))))
                .isEqualTo(
                        expected(409, "DATA_CONFLICT", "Data Conflict", "This change conflicts with existing data."));
    }

    @Test
    void signInAndPermissionErrors() {
        assertThat(describe(handler.handleInvalidCredentials(new InvalidCredentialsException())))
                .isEqualTo(expected(401, "INVALID_CREDENTIALS", "Invalid Credentials", "Invalid credentials"));
        assertThat(describe(handler.handleAccessDenied(new AccessDeniedAppException())))
                .isEqualTo(expected(403, "ACCESS_DENIED", "Access Denied", "You do not have access to this resource"));
        assertThat(describe(handler.handleMethodSecurityDenied(new AccessDeniedException("internal"))))
                .isEqualTo(expected(403, "ACCESS_DENIED", "Access Denied", "You do not have access to this resource"));
        assertThat(describe(handler.handleAdminCeiling(new AdminCeilingException())))
                .isEqualTo(expected(
                        403, "ACCESS_DENIED", "Access Denied", "Your role does not allow this action on that account"));
        assertThat(describe(handler.handleSelfDeleteForbidden(
                        new SelfDeleteForbiddenException(UUID.randomUUID(), UUID.randomUUID()))))
                .isEqualTo(
                        expected(403, "SELF_DELETE_FORBIDDEN", "Self Delete Forbidden", "Self-deletion is forbidden"));
    }

    @Test
    void everyWayOfNotFindingSomethingAnswersTheSame() {
        String notFound = expected(404, "NOT_FOUND", "Not Found", "Resource not found");

        assertThat(describe(handler.handleNotFound(new NotFoundException()))).isEqualTo(notFound);
        assertThat(describe(handler.handleEmptyResult(new EmptyResultDataAccessException(1))))
                .isEqualTo(notFound);
        assertThat(describe(
                        handler.handleUnknownPath(new NoResourceFoundException(HttpMethod.GET, "/nowhere", "nowhere"))))
                .isEqualTo(notFound);
    }

    @Test
    void anUnconfirmedStartOrStop() {
        assertThat(describe(handler.handleStatusConfirmationTimeout(new StatusConfirmationTimeoutException(1L, true))))
                .isEqualTo(expected(
                        504,
                        "STATUS_CONFIRMATION_TIMEOUT",
                        "Status Confirmation Timeout",
                        "Timed out waiting for the application's status to confirm the requested change"));
    }

    @Test
    void invalidFieldsAreListed() throws Exception {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "request");
        result.addError(new FieldError("request", "username", "must not be blank"));
        result.addError(new FieldError("request", "role", null, false, null, null, null));
        MethodParameter parameter = new MethodParameter(Object.class.getMethod("equals", Object.class), 0);

        ResponseEntity<ProblemDetail> response =
                handler.handleValidation(new MethodArgumentNotValidException(parameter, result));

        Map<String, String> details = new LinkedHashMap<>();
        details.put("username", "must not be blank");
        details.put("role", "invalid");
        assertThat(response.getBody().getProperties())
                .containsExactly(Map.entry("code", "VALIDATION_FAILED"), Map.entry("details", details));
        assertThat(response.getBody().getDetail()).isEqualTo("Request body validation failed");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void failedScriptChecksListTheFindings() {
        List<Map<String, String>> findings = List.of(Map.of("line", "1"));

        ResponseEntity<ProblemDetail> response =
                handler.handleShellCheckFailed(new ShellCheckValidator.ShellCheckFailedException(findings));

        assertThat(response.getBody().getProperties())
                .containsExactly(Map.entry("code", "SHELLCHECK_FAILED"), Map.entry("details", findings));
        assertThat(response.getBody().getTitle()).isEqualTo("Shellcheck Failed");
        assertThat(response.getBody().getDetail()).isEqualTo("Script failed ShellCheck validation");
    }

    @Test
    void powershellSyntaxFailureHasCodeAndDetails() {
        List<Map<String, String>> findings = List.of(Map.of("script", "start", "line", "2", "message", "bad"));

        ResponseEntity<ProblemDetail> response =
                handler.handlePowerShellSyntaxFailed(new PowerShellSyntaxCheck.SyntaxErrorException(findings));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().getProperties())
                .containsExactly(Map.entry("code", "POWERSHELL_SYNTAX_FAILED"), Map.entry("details", findings));
        assertThat(response.getBody().getDetail())
                .isEqualTo("PowerShell syntax error in the start script at line 2: bad");
    }

    @Test
    void unreadableAndUnsupportedRequests() throws Exception {
        assertThat(describe(handler.handleUnreadableBody(
                        new HttpMessageNotReadableException("internal", new MockHttpInputMessage(new byte[0])))))
                .isEqualTo(expected(400, "VALIDATION_FAILED", "Validation Failed", "Request body could not be parsed"));
        assertThat(describe(handler.handleStandardMvc(new HttpRequestMethodNotSupportedException("PATCH"))))
                .isEqualTo(expected(405, "METHOD_NOT_ALLOWED", "Method Not Allowed", "Method not allowed"));
        assertThat(describe(handler.handleStandardMvc(new HttpMediaTypeNotSupportedException("text"))))
                .isEqualTo(expected(415, "UNSUPPORTED_MEDIA_TYPE", "Unsupported Media Type", "Unsupported media type"));
        assertThat(describe(handler.handleStandardMvc(new MissingServletRequestParameterException("id", "long"))))
                .isEqualTo(expected(400, "VALIDATION_FAILED", "Validation Failed", "Invalid request parameter"));
    }

    @Test
    void statusExceptionsKeepTheirStatusAndReason() {
        assertThat(describe(handler.handleResponseStatus(new ResponseStatusException(HttpStatus.BAD_REQUEST, "why"))))
                .isEqualTo(expected(400, "VALIDATION_FAILED", "Validation Failed", "why"));
        assertThat(describe(handler.handleResponseStatus(new ResponseStatusException(HttpStatus.BAD_REQUEST))))
                .isEqualTo(expected(400, "VALIDATION_FAILED", "Validation Failed", "Request rejected"));
        assertThat(describe(handler.handleResponseStatus(new ResponseStatusException(HttpStatus.CONFLICT))))
                .isEqualTo(expected(409, "CONFLICT", "Conflict", "Conflict"));
        assertThat(describe(handler.handleResponseStatus(
                        new ResponseStatusException(HttpStatus.BAD_GATEWAY, "internal reason"))))
                .isEqualTo(expected(500, "INTERNAL_ERROR", "Internal Error", "An internal error occurred"));
    }

    @Test
    void unexpectedAndDatabaseErrorsRevealNothing() {
        String internal = expected(500, "INTERNAL_ERROR", "Internal Error", "An internal error occurred");

        assertThat(describe(handler.handleAny(new IllegalStateException("secret internals"))))
                .isEqualTo(internal);
        assertThat(describe(handler.handleDataAccess(new IllegalStateException("not a lock"))))
                .isEqualTo(internal);
        assertThat(describe(handler.handleDataAccess(
                        new RuntimeException(new java.sql.SQLException("database is locked")))))
                .isEqualTo("503 | {Content-Type=application/problem+json, Retry-After=1} | "
                        + "https://errors.watchtower.app/DATABASE_BUSY | Database Busy | "
                        + "The service is busy. Please retry in a moment. | {code=DATABASE_BUSY}");
    }
}
