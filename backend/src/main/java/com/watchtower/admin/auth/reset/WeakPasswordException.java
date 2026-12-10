package com.watchtower.admin.auth.reset;

/** The new password fails {@code PasswordPolicy}. The message says why. */
public class WeakPasswordException extends RuntimeException {

    public WeakPasswordException(String message) {
        super(message);
    }
}
