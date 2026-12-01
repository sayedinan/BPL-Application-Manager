package com.bpl.orderapp.admin.ratelimit;

/**
 * Too many password attempts. {@code GlobalExceptionHandler} answers 429 and puts the wait in the
 * {@code Retry-After} header.
 */
public class TooManyRequestsException extends RuntimeException {

    private final long retryAfterSeconds;

    public TooManyRequestsException(long retryAfterSeconds) {
        super("Too many attempts");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
