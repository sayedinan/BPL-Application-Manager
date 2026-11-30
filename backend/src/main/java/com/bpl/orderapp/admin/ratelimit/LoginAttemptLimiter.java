package com.bpl.orderapp.admin.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Slows password guessing (SPEC §8.6). Counted per username AND client address,
 * so someone guessing from elsewhere cannot lock the real user out. It does not
 * stop guessing spread across many addresses on its own, so a looser count per
 * username alone (all addresses together) caps that too. The account count is
 * deliberately much higher than the per-address one: it only trips under a
 * distributed attack, and it clears as soon as the real user signs in.
 */
@Component
public class LoginAttemptLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptLimiter.class);

    private final RateLimiter attempts;
    private final RateLimiter accountAttempts;
    private final ClientAddress clientAddress;

    public LoginAttemptLimiter(
            @Value("${rate-limit.login-failures:10}") int failures,
            @Value("${rate-limit.login-failure-window:15m}") Duration window,
            @Value("${rate-limit.login-failures-per-account:50}") int accountFailures,
            ClientAddress clientAddress) {
        this.attempts = new RateLimiter(failures, window);
        this.accountAttempts = new RateLimiter(accountFailures, window);
        this.clientAddress = clientAddress;
    }

    /**
     * Counts an attempt BEFORE the password is checked, so parallel requests
     * cannot all slip through. Call {@link #succeeded} to clear the count.
     */
    public void acquire(String username, HttpServletRequest request) {
        long wait = attempts.tryAcquire(key(username, request));
        if (wait == 0) {
            wait = accountAttempts.tryAcquire(username.toLowerCase(Locale.ROOT));
        }
        if (wait > 0) {
            // No username: this runs before the lookup, so it may be a mistyped password.
            log.warn("Password attempts blocked from {}", clientAddress.of(request));
            throw new TooManyRequestsException(wait);
        }
    }

    public void succeeded(String username, HttpServletRequest request) {
        attempts.reset(key(username, request));
        accountAttempts.reset(username.toLowerCase(Locale.ROOT));
    }

    private String key(String username, HttpServletRequest request) {
        return clientAddress.of(request) + '|' + username.toLowerCase(Locale.ROOT);
    }
}
