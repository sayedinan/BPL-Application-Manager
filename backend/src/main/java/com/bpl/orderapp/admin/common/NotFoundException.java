package com.bpl.orderapp.admin.common;

/**
 * Something asked for does not exist. {@link GlobalExceptionHandler} answers 404 with one generic
 * message that does not repeat the requested ID.
 */
public class NotFoundException extends RuntimeException {

    public NotFoundException() {
        super("Resource not found");
    }
}
