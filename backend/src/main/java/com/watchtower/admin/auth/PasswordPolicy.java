package com.watchtower.admin.auth;

import java.util.Locale;
import java.util.regex.Pattern;

/** Rejects passwords that are easy to guess, on top of the character-class rule on the request. */
public final class PasswordPolicy {

    private static final Pattern WORD_SYMBOL_FEW_DIGITS = Pattern.compile("^[A-Za-z]+[^A-Za-z0-9]\\d{1,4}$");
    private static final Pattern COMMON_START = Pattern.compile(
            "^(password|passw0rd|admin|welcome|qwerty|letmein|changeme|iloveyou|watchtower)", Pattern.CASE_INSENSITIVE);

    private PasswordPolicy() {}

    /** Returns why the password is too guessable, or null if it is acceptable. */
    public static String weakness(String password, String username) {
        if (username != null
                && !username.isBlank()
                && password.toLowerCase(Locale.ROOT).contains(username.toLowerCase(Locale.ROOT))) {
            return "must not contain your username";
        }
        if (COMMON_START.matcher(password).find()) {
            return "must not start with a common word such as \"password\" or \"admin\"";
        }
        if (WORD_SYMBOL_FEW_DIGITS.matcher(password).matches()) {
            return "must not be a single word followed by a symbol and a few digits (for example Name@123)";
        }
        return null;
    }
}
