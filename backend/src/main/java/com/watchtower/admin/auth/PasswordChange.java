package com.watchtower.admin.auth;

import com.watchtower.admin.auth.dto.ChangePasswordRequest;
import com.watchtower.admin.common.InvalidCredentialsException;
import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import com.watchtower.admin.websocket.LiveSocketRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.ArrayList;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.web.server.ResponseStatusException;

/**
 * The steps of changing one's own password, except the rate limit, the check of the current password
 * and the audit entries, which stay in {@link AuthController}.
 *
 * <p>Not a Spring bean: {@link AuthController} creates it. The caller must call the steps in this
 * order: {@link #signedInUser}, (check of the old password), {@link #requireAcceptableNewPassword},
 * {@link #saveNewPassword}, {@link #endOtherSessions}.
 */
final class PasswordChange {

    private static final Logger log = LoggerFactory.getLogger(PasswordChange.class);

    /**
     * A valid bcrypt hash that belongs to no account. Comparing against it when a username is unknown
     * costs about as much time as checking a real password.
     */
    static final String DUMMY_BCRYPT_HASH = "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder encoder;
    private final FindByIndexNameSessionRepository<?> sessionRepository;
    private final LiveSocketRegistry liveSockets;

    PasswordChange(
            UserRepository userRepository,
            BCryptPasswordEncoder encoder,
            FindByIndexNameSessionRepository<?> sessionRepository,
            LiveSocketRegistry liveSockets) {
        this.userRepository = userRepository;
        this.encoder = encoder;
        this.sessionRepository = sessionRepository;
        this.liveSockets = liveSockets;
    }

    /**
     * The account of the session. The username in the request is ignored on purpose.
     *
     * @throws InvalidCredentialsException if nobody is signed in or the account no longer exists
     */
    User signedInUser(ChangePasswordRequest request) {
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
    void requireAcceptableNewPassword(ChangePasswordRequest request, String username) {
        if (request.newPassword().equals(request.oldPassword())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "New password must differ from the current password");
        }
        String weakness = PasswordPolicy.weakness(request.newPassword(), username);
        if (weakness != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "New password " + weakness);
        }
    }

    /** Stores the hash of the new password and clears the "must change password" flag. */
    void saveNewPassword(User user, String newPassword) {
        user.setPasswordHash(encoder.encode(newPassword));
        user.setMustChangePassword(false);
        userRepository.save(user);
    }

    /**
     * Signs out every other device, for example a stolen or forgotten "remember me" session. The live
     * connections are all closed, including this tab's, which then reconnects on the session that was
     * kept.
     *
     * @return false if that failed: the password is already changed, so the request still succeeds
     */
    boolean endOtherSessions(String username, HttpServletRequest httpRequest) {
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
}
