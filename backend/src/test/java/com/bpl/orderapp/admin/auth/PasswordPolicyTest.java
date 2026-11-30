package com.bpl.orderapp.admin.auth;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class PasswordPolicyTest {

    @Test
    void rejectsWordSymbolFewDigits() {
        assertNotNull(PasswordPolicy.weakness("Rony@123", "someone"));
        assertNotNull(PasswordPolicy.weakness("Summer#2024", "someone"));
    }

    @Test
    void rejectsPasswordsContainingTheUsername() {
        assertNotNull(PasswordPolicy.weakness("xx-Rony-Is-Here-9!", "rony"));
    }

    @Test
    void rejectsCommonStarts() {
        assertNotNull(PasswordPolicy.weakness("Password-with-extra-words1!", "someone"));
    }

    @Test
    void acceptsALongerMixedPassword() {
        assertNull(PasswordPolicy.weakness("Blue-Tractor-Crosses-7-Rivers!", "someone"));
    }
}
