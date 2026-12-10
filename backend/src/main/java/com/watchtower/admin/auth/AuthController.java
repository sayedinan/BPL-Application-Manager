package com.watchtower.admin.auth;

import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.auth.dto.ChangePasswordRequest;
import com.watchtower.admin.auth.dto.ForgotPasswordRequest;
import com.watchtower.admin.auth.dto.LoginRequest;
import com.watchtower.admin.auth.dto.LoginResponse;
import com.watchtower.admin.auth.dto.MeResponse;
import com.watchtower.admin.auth.dto.ResetPasswordRequest;
import com.watchtower.admin.auth.reset.InvalidResetTokenException;
import com.watchtower.admin.auth.reset.PasswordResetService;
import com.watchtower.admin.common.InvalidCredentialsException;
import com.watchtower.admin.notification.EmailNotificationService;
import com.watchtower.admin.ratelimit.LoginAttemptLimiter;
import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserApplicationAssignmentRepository;
import com.watchtower.admin.user.UserRepository;
import com.watchtower.admin.websocket.LiveSocketRegistry;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sign-in, sign-out, "who am I" and changing one's own password.
 *
 * <p>Rules that must stay true:
 * <ul>
 *   <li>An unknown username and a wrong password get the same 401, and both do one bcrypt comparison, so
 *       the answer is the same and the time taken should be similar. (The time was not measured.)
 *   <li>A password is never logged or audited. For an unknown username the typed name is not recorded
 *       either, because people sometimes type their password into the username box.
 *   <li>Password guessing is limited by {@link LoginAttemptLimiter}, at sign-in and when changing a
 *       password.
 *   <li>A password change only ever changes the account of the session, whatever the request says.
 *   <li>A failed audit write is logged and does not change the answer.
 * </ul>
 *
 * <p>These addresses can be reached without a session (see {@code SecurityConfig}), except
 * change-password, so the methods check who is asking.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private static final String FORGOT_PASSWORD_ANSWER =
            "If the account exists and has an email, we've sent a link. Otherwise, ask an admin to reset your password.";

    private final UserApplicationAssignmentRepository assignmentRepository;
    private final BCryptPasswordEncoder encoder;
    private final AuditWriter auditWriter;
    private final UserRepository userRepository;
    private final LoginAttemptLimiter attemptLimiter;
    private final LiveSocketRegistry liveSockets;
    private final SignInSession signInSession;
    private final PasswordChange passwordChange;
    private final PasswordResetService passwordResetService;
    private final SessionRevoker sessionRevoker;
    private final ObjectProvider<EmailNotificationService> emailService;
    private final String publicUrl;

    public AuthController(
            UserApplicationAssignmentRepository assignmentRepository,
            BCryptPasswordEncoder encoder,
            SecurityContextRepository securityContextRepository,
            AuditWriter auditWriter,
            UserRepository userRepository,
            FindByIndexNameSessionRepository<?> sessionRepository,
            LoginAttemptLimiter attemptLimiter,
            LiveSocketRegistry liveSockets,
            PasswordResetService passwordResetService,
            SessionRevoker sessionRevoker,
            ObjectProvider<EmailNotificationService> emailService,
            @Value("${app.public-url:https://localhost:8443}") String publicUrl) {
        this.passwordResetService = passwordResetService;
        this.sessionRevoker = sessionRevoker;
        this.emailService = emailService;
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
        this.liveSockets = liveSockets;
        this.attemptLimiter = attemptLimiter;
        this.assignmentRepository = assignmentRepository;
        this.encoder = encoder;
        this.auditWriter = auditWriter;
        this.userRepository = userRepository;
        this.signInSession = new SignInSession(securityContextRepository);
        this.passwordChange = new PasswordChange(userRepository, encoder, sessionRepository, liveSockets);
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        // Throws 429 once this username has had too many tries from this address.
        // Applies to unknown usernames too, so it reveals nothing about them.
        attemptLimiter.acquire(request.username(), httpRequest);

        Optional<User> found = userRepository.findByUsername(request.username());
        if (found.isEmpty()) {
            log.info("Login attempt for an unknown user");
            encoder.matches(request.password(), PasswordChange.DUMMY_BCRYPT_HASH);
            audit("LOGIN", "(unknown user)", "UNKNOWN", null, "FAILURE", httpRequest, "failed LOGIN (unknown user)");
            throw new InvalidCredentialsException();
        }

        User user = found.get();
        UUID id = user.getId();
        String username = user.getUsername();
        String role = user.getRole();
        boolean mustChangePassword = user.isMustChangePassword();

        if (!encoder.matches(request.password(), user.getPasswordHash())) {
            log.info("Login failed: invalid password for user '{}'", username);
            audit("LOGIN", username, role, id, "FAILURE", httpRequest, "failed LOGIN (user id=" + id + ")");
            throw new InvalidCredentialsException();
        }
        attemptLimiter.succeeded(request.username(), httpRequest);

        signInSession.start(username, role, request.remember(), httpRequest, httpResponse);

        log.info("Login succeeded for user '{}' (role={}); session established", username, role);
        audit("LOGIN", username, role, id, "SUCCESS", httpRequest, "successful LOGIN (user id=" + id + ")");
        return ResponseEntity.ok(new LoginResponse(id, username, role, mustChangePassword));
    }

    /**
     * Changes the signed-in user's password. It asks for the current one again, so that someone using an
     * unattended session cannot take over the account. It ends the user's other sessions and keeps this
     * one.
     */
    @PostMapping("/change-password")
    public ResponseEntity<LoginResponse> changePassword(
            @Valid @RequestBody ChangePasswordRequest request, HttpServletRequest httpRequest) {
        User user = passwordChange.signedInUser(request);
        UUID id = user.getId();
        String username = user.getUsername();
        String role = user.getRole();

        // A signed-in session must not be a way to guess the password quickly.
        attemptLimiter.acquire(username, httpRequest);

        if (!encoder.matches(request.oldPassword(), user.getPasswordHash())) {
            log.info("Change-password rejected: wrong current password for user '{}'", username);
            audit(
                    "CHANGE_PASSWORD",
                    username,
                    role,
                    id,
                    "FAILURE",
                    httpRequest,
                    "failed CHANGE_PASSWORD (user id=" + id + ")");
            throw new InvalidCredentialsException();
        }
        attemptLimiter.succeeded(username, httpRequest);
        passwordChange.requireAcceptableNewPassword(request, username);

        passwordChange.saveNewPassword(user, request.newPassword());
        log.info("Change-password succeeded for user '{}'", username);

        // The new password is saved, so this request succeeded even if the other sessions cannot be ended
        // now. The audit entry says so, so that an Admin can see that they are still open.
        boolean otherSessionsEnded = passwordChange.endOtherSessions(username, httpRequest);
        audit(
                "CHANGE_PASSWORD",
                username,
                role,
                id,
                "SUCCESS",
                httpRequest,
                "CHANGE_PASSWORD (user id=" + id + ")",
                otherSessionsEnded ? Map.of() : Map.of("otherSessionsEnded", false));
        return ResponseEntity.ok(new LoginResponse(id, username, role, false));
    }

    /**
     * Starts a password reset. The answer is the same for every input, so it cannot be used to find out
     * which accounts exist. The only difference is whether an email is handed to the background sender.
     * Neither the typed text, the token nor the link is logged or audited.
     */
    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, String>> forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest request, HttpServletRequest httpRequest) {
        Optional<PasswordResetService.IssuedReset> issued = passwordResetService.issue(request.usernameOrEmail());
        if (issued.isPresent()) {
            PasswordResetService.IssuedReset reset = issued.get();
            EmailNotificationService mail = emailService.getIfAvailable();
            if (mail == null) {
                log.warn("Password reset requested but email is not configured; no password reset email was sent");
            } else {
                mail.sendPasswordReset(
                        reset.email(), reset.username(), publicUrl + "/reset-password#token=" + reset.rawToken());
            }
            User target = userRepository.findByUsername(reset.username()).orElse(null);
            audit(
                    "PASSWORD_RESET_REQUEST",
                    reset.username(),
                    target == null ? "UNKNOWN" : target.getRole(),
                    target == null ? null : target.getId(),
                    "SUCCESS",
                    httpRequest,
                    "PASSWORD_RESET_REQUEST (user='" + reset.username() + "')");
        } else {
            audit(
                    "PASSWORD_RESET_REQUEST",
                    "(unknown user)",
                    "UNKNOWN",
                    null,
                    "FAILURE",
                    httpRequest,
                    "failed PASSWORD_RESET_REQUEST (unknown user)");
        }
        return ResponseEntity.ok(Map.of("message", FORGOT_PASSWORD_ANSWER));
    }

    /** Sets a new password from an emailed token, and ends every session of the user. 204 on success. */
    @PostMapping("/reset-password")
    public ResponseEntity<Void> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request, HttpServletRequest httpRequest) {
        String username;
        try {
            username = passwordResetService.consume(request.token(), request.newPassword());
        } catch (InvalidResetTokenException e) {
            audit(
                    "PASSWORD_RESET",
                    "(unknown user)",
                    "UNKNOWN",
                    null,
                    "FAILURE",
                    httpRequest,
                    "failed PASSWORD_RESET (invalid token)");
            throw e;
        }
        // Only the name the service returned is used from here on.
        sessionRevoker.revoke(username);
        log.info("Password reset for user '{}'", username);
        User target = userRepository.findByUsername(username).orElse(null);
        audit(
                "PASSWORD_RESET",
                username,
                target == null ? "UNKNOWN" : target.getRole(),
                target == null ? null : target.getId(),
                "SUCCESS",
                httpRequest,
                "PASSWORD_RESET (user='" + username + "')");
        return ResponseEntity.noContent().build();
    }

    /**
     * Who is signed in. The web app calls this on every page load. The session only holds the username
     * and role from sign-in; the account is found by that username and read from the database again.
     *
     * <p>401 without a session, or if the account no longer exists.
     */
    @GetMapping("/me")
    public ResponseEntity<MeResponse> me() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null
                || !auth.isAuthenticated()
                || auth.getPrincipal() == null
                || "anonymousUser".equals(auth.getPrincipal())) {
            throw new InvalidCredentialsException();
        }
        String username = auth.getPrincipal().toString();

        Optional<User> found = userRepository.findByUsername(username);
        if (found.isEmpty()) {
            log.info("/auth/me rejected: user '{}' not found", username);
            throw new InvalidCredentialsException();
        }
        User user = found.get();
        List<Long> assignedApplicationIds = assignmentRepository.findApplicationIdsByUserId(user.getId());

        return ResponseEntity.ok(new MeResponse(
                user.getId(),
                username,
                user.getRole(),
                user.isMustChangePassword(),
                assignedApplicationIds,
                user.getEmail(),
                user.getPhoneNumber()));
    }

    /**
     * Ends this session only; other devices stay signed in. Always answers 204, also when nobody was
     * signed in, and in that case nothing is audited.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        // Read who it is BEFORE the session ends: afterwards nobody is left to name in the audit entry.
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String actor = (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal()))
                ? auth.getName()
                : null;
        String actorRole = (actor == null || auth == null)
                ? null
                : auth.getAuthorities().stream()
                        .map(a -> a.getAuthority().replaceFirst("^ROLE_", ""))
                        .findFirst()
                        .orElse("UNKNOWN");

        HttpSession session = httpRequest.getSession(false);
        if (session != null) {
            // The session id is not logged: while the session lives, it works like a password.
            log.info("Logout: invalidating the session");
            String sessionId = session.getId();
            session.invalidate();
            liveSockets.closeForHttpSession(sessionId);
        } else {
            log.info("Logout: no active session (idempotent 204)");
        }
        SecurityContextHolder.clearContext();
        httpResponse.addCookie(expiredSessionCookie());

        if (actor != null) {
            audit("LOGOUT", actor, actorRole, null, "SUCCESS", httpRequest, "LOGOUT (user='" + actor + "')");
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * Tells the browser to drop the session cookie. When a session is ended, Spring Session does this
     * too; adding it here also covers a request that has no live session to end.
     */
    private static Cookie expiredSessionCookie() {
        Cookie cookie = new Cookie("SESSION", "");
        cookie.setPath("/");
        cookie.setHttpOnly(true);
        cookie.setMaxAge(0);
        return cookie;
    }

    /**
     * Best effort.
     *
     * @param what names the entry in the warning if it cannot be written
     */
    private void audit(
            String action,
            String actor,
            String actorRole,
            UUID targetUserId,
            String result,
            HttpServletRequest httpRequest,
            String what) {
        audit(action, actor, actorRole, targetUserId, result, httpRequest, what, Map.of());
    }

    private void audit(
            String action,
            String actor,
            String actorRole,
            UUID targetUserId,
            String result,
            HttpServletRequest httpRequest,
            String what,
            Map<String, Object> detail) {
        AuditWriter.bestEffort(
                what,
                () -> auditWriter.write(
                        action, actor, actorRole, null, null, targetUserId, detail, result, httpRequest));
    }
}
