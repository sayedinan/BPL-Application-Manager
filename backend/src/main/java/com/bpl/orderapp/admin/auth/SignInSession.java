package com.bpl.orderapp.admin.auth;

import com.bpl.orderapp.admin.security.SessionConfig;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;

/**
 * Creates the session after a correct password.
 *
 * <p>We check the password ourselves, so Spring Security does not do this for us: without saving the
 * security context, no session would be stored and no cookie sent. The session holds the username and
 * the role, as the authority {@code ROLE_<role>}, which {@code hasRole(...)} checks use.
 */
final class SignInSession {

    private static final int REMEMBER_ME_DAYS = 30;

    private final SecurityContextRepository securityContextRepository;

    SignInSession(SecurityContextRepository securityContextRepository) {
        this.securityContextRepository = securityContextRepository;
    }

    /** @param remember keep the user signed in after the browser closes (see {@code SessionConfig}) */
    void start(
            String username,
            String role,
            boolean remember,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        // Always a new session and cookie, so that a session ID planted before sign-in is useless
        // (session fixation).
        HttpSession oldSession = httpRequest.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }

        // Must be set BEFORE the session is created: the cookie is written at that moment.
        if (remember) {
            httpRequest.setAttribute(SessionConfig.REMEMBER_ME_ATTR, Boolean.TRUE);
        }

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                username, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, httpRequest, httpResponse);

        if (remember) {
            HttpSession newSession = httpRequest.getSession();
            newSession.setMaxInactiveInterval(REMEMBER_ME_DAYS * 24 * 60 * 60);
            // Lets the WebSocket browser-closed detector leave this session alone.
            newSession.setAttribute(SessionConfig.REMEMBER_ME_SESSION_ATTR, Boolean.TRUE);
        }
    }
}
