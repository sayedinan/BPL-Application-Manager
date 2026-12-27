package com.watchtower.admin.security;

import com.watchtower.admin.ratelimit.ClientAddress;
import com.watchtower.admin.ratelimit.RateLimitFilter;
import com.watchtower.admin.user.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;

/**
 * What every request passes through before it reaches a controller (SPEC section 8).
 *
 * <p>Sign-in works with a session cookie. {@code AuthController} checks the password and stores who the
 * user is in the session; this chain then only requires that a session exists. Login, "who am I", logout
 * and the health check are open, so that the controllers can answer them in their own way. A GET of
 * the public interface texts is open too, because the sign-in page shows them. A request without a
 * session gets 401 (not Spring's usual 403), which sends the browser to the sign-in page.
 *
 * <p>Our own filters, in {@code addFilter...} calls below: an age limit on sessions, rate limits, the
 * CSRF header, and the forced password change. Spring's own CSRF protection is off and replaced by
 * {@link CsrfHeaderFilter}.
 *
 * <p>Apart from creating Admins, roles are <em>not</em> checked here by address. Each controller checks
 * for itself: most use {@link AccessGuard} or {@code @PreAuthorize}, health calls {@link Rbac}, and the
 * application list compares the role in its own code. A new endpoint is open to every signed-in user
 * until you add a check.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    /**
     * SPEC §8.5. The Caddyfile sends this same policy for the web page itself; a
     * test fails if the two drift apart. {@code 'self'} also covers the same-origin
     * WebSocket.
     */
    static final String CONTENT_SECURITY_POLICY =
            "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
                    + "font-src 'self'; connect-src 'self'; object-src 'none'; frame-ancestors 'none'; "
                    + "base-uri 'self'; form-action 'self'";

    static final String PERMISSIONS_POLICY = "camera=(), microphone=(), geolocation=(), payment=(), usb=()";

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            ClientAddress clientAddress,
            UserRepository userRepository,
            @Value("${rate-limit.login-per-second:10}") int loginPerSecond,
            @Value("${rate-limit.api-per-ip-per-minute:6000}") int apiPerAddressPerMinute,
            @Value("${rate-limit.api-per-user-per-minute:1200}") int apiPerUserPerMinute,
            @Value("${rate-limit.password-reset-per-minute:5}") int passwordResetPerMinute)
            throws Exception {
        http
                // Spring's token-based CSRF is off; CsrfHeaderFilter below requires a
                // custom header on every state-changing request instead.
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth.requestMatchers(
                                "/api/v1/auth/login",
                                "/api/v1/auth/me",
                                "/api/v1/auth/logout",
                                "/api/v1/auth/forgot-password",
                                "/api/v1/auth/reset-password",
                                "/actuator/health")
                        .permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/public/ui-overrides")
                        .permitAll()
                        // Checked here so a non-Sys.Admin is refused before the request body is validated.
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/users/create-admin")
                        .hasRole("SYS_ADMIN")
                        .anyRequest()
                        .authenticated())

                // Unauthenticated access to protected paths must be 401 (not
                // Spring's default 403) so the SPA's expired-session redirect fires.
                .exceptionHandling(e -> e.authenticationEntryPoint(
                        new org.springframework.security.web.authentication.HttpStatusEntryPoint(
                                org.springframework.http.HttpStatus.UNAUTHORIZED)))

                // A session is created only when something is stored in it, at sign-in.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))

                // Browser security headers. Spring already adds nosniff,
                // X-Frame-Options: DENY and, over HTTPS, HSTS.
                .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", PERMISSIONS_POLICY)))

                // After the session's user is loaded, so limits can be per user.
                .addFilterAfter(
                        new RateLimitFilter(
                                clientAddress,
                                loginPerSecond,
                                apiPerAddressPerMinute,
                                apiPerUserPerMinute,
                                passwordResetPerMinute),
                        SecurityContextHolderFilter.class)

                // CSRF defence (see CsrfHeaderFilter). Both run in the order added here.
                .addFilterBefore(new CsrfHeaderFilter(), AuthorizationFilter.class)
                .addFilterBefore(new PasswordChangeRequiredFilter(userRepository), AuthorizationFilter.class)

                // Absolute 90-day cap on any login, including sliding
                // "remember me" sessions. Runs before the context is loaded,
                // so an over-age session is treated as unauthenticated.
                .addFilterBefore(new AbsoluteSessionLifetimeFilter(), SecurityContextHolderFilter.class);

        return http.build();
    }

    /**
     * Where {@code AuthController} stores who signed in: in the session, which Spring Session keeps in
     * the database.
     */
    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }
}
