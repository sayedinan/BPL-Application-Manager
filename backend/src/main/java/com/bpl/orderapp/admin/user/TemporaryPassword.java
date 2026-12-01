package com.bpl.orderapp.admin.user;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Makes a one-time password, for a new account or a reset: 24 random bytes written as 32 URL-safe
 * characters. The user must change it at the next sign-in.
 */
public final class TemporaryPassword {

    private static final SecureRandom RANDOM = new SecureRandom();

    private TemporaryPassword() {}

    public static String generate() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
