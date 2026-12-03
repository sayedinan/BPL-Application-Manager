package com.watchtower.admin.common;

public class IdempotencyConflictException extends RuntimeException {
    public IdempotencyConflictException() {
        super("Duplicate idempotency key");
    }
}
