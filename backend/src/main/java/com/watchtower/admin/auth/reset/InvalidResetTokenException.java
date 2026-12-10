package com.watchtower.admin.auth.reset;

/** The reset token is unknown, already used or expired. */
public class InvalidResetTokenException extends RuntimeException {

    public InvalidResetTokenException() {
        super("This link is invalid or has expired. Request a new one.");
    }
}
