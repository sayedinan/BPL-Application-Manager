package com.bpl.orderapp.admin.auth;

import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.auth.dto.ChangePasswordRequest;
import com.bpl.orderapp.admin.auth.dto.LoginRequest;
import com.bpl.orderapp.admin.auth.dto.LoginResponse;
import com.bpl.orderapp.admin.auth.dto.MeResponse;
import com.bpl.orderapp.admin.common.InvalidCredentialsException;
import com.bpl.orderapp.admin.ratelimit.LoginAttemptLimiter;
import com.bpl.orderapp.admin.user.User;
import com.bpl.orderapp.admin.user.UserApplicationAssignmentRepository;
import com.bpl.orderapp.admin.user.UserRepository;
import com.bpl.orderapp.admin.websocket.LiveSocketRegistry;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.server.ResponseStatusException;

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

    /**
     * A valid bcrypt hash that belongs to no account. Comparing against it when a username is unknown
     * costs about as much time as checking a real password.
     */
    private static final String DUMMY_BCRYPT_HASH = "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private final UserApplicationAssignmentRepository assignmentRepository;
    private final BCryptPasswordEncoder encoder;
    private final AuditWriter auditWriter;
    private final UserRepository userRepository;
    private final FindByIndexNameSessionRepository<?> sessionRepository;
    private final LoginAttemptLimiter attemptLimiter;
    private final LiveSocketRegistry liveSockets;
    private final SignInSession signInSession;

    public AuthController(
            UserApplicationAssignmentRepository assignmentRepository,
            BCryptPasswordEncoder encoder,
            SecurityContextRepository securityContextRepository,
            AuditWriter auditWriter,
            UserRepository userRepository,
            FindByIndexNameSessionRepository<?> sessionRepository,
            LoginAttemptLimiter attemptLimiter,
            LiveSocketRegistry liveSockets) {
        this.liveSockets = liveSockets;
        this.attemptLimiter = attemptLimiter;
        this.sessionRepository = sessionRepository;
        this.assignmentRepository = assignmentRepository;
        this.encoder = encoder;
        this.auditWriter = auditWriter;
        this.userRepository = userRepository;
        this.signInSession = new SignInSession(securityContextRepository);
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
            encoder.matches(request.password(), DUMMY_BCRYPT_HASH);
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
        User user = signedInUserForPasswordChange(request);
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
        requireAcceptableNewPassword(request, username);

        user.setPasswordHash(encoder.encode(request.newPassword()));
        user.setMustChangePassword(false);
        userRepository.save(user);
        log.info("Change-password succeeded for user '{}'", username);

        // The new password is saved, so this request succeeded even if the other sessions cannot be ended
        // now. The audit entry says so, so that an Admin can see that they are still open.
        boolean otherSessionsEnded = endOtherSessions(username, httpRequest);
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

    /** The account of the session. The username in the request is ignored on purpose. */
    private User signedInUserForPasswordChange(ChangePasswordRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null
                || !auth.isAuthenticated()
                || auth.getName() == null
                || "anonymousUser".equals(auth.getName())) {
            throw new InvalidCredentialsException();
        }
        String username = auth.getName();
        Optional<User> found = userRepository.findByUsername(username);
        if (found.isEmpty()) {
            log.info("Change-password attempt for unknown user: '{}'", username);
            encoder.matches(request.oldPassword(), DUMMY_BCRYPT_HASH);
            throw new InvalidCredentialsException();
        }
        return found.get();
    }

    /** Length and kinds of characters are already checked on the request. */
    private static void requireAcceptableNewPassword(ChangePasswordRequest request, String username) {
        if (request.newPassword().equals(request.oldPassword())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "New password must differ from the current password");
        }
        String weakness = PasswordPolicy.weakness(request.newPassword(), username);
        if (weakness != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "New password " + weakness);
        }
    }

    /**
     * Signs out every other device, for example a stolen or forgotten "remember me" session. The live
     * connections are all closed, including this tab's, which then reconnects on the session that was
     * kept.
     *
     * @return false if that failed: the password is already changed, so the request still succeeds
     */
    private boolean endOtherSessions(String username, HttpServletRequest httpRequest) {
        try {
            HttpSession currentSession = httpRequest.getSession(false);
            String keepSessionId = currentSession != null ? currentSession.getId() : null;
            new ArrayList<>(sessionRepository.findByPrincipalName(username).keySet())
                    .stream().filter(sid -> !sid.equals(keepSessionId)).forEach(sessionRepository::deleteById);
            liveSockets.closeForUser(username);
            return true;
        } catch (RuntimeException e) {
            log.error("Could not end the other sessions of user '{}' after a password change", username, e);
            return false;
        }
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
        try {
            auditWriter.write(action, actor, actorRole, null, null, targetUserId, detail, result, httpRequest);
        } catch (Exception e) {
            log.warn("Audit write failed for {}", what, e);
        }
    }
}
