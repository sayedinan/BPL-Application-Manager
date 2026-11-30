package com.bpl.orderapp.admin.application;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs the real ShellCheck binary: a mocked validator cannot catch a wrong JSON field name. */
class ShellCheckValidatorTest {

    private final ShellCheckValidator validator = new ShellCheckValidator();

    @BeforeEach
    void requireShellCheck() throws Exception {
        boolean available;
        try {
            available = new ProcessBuilder("shellcheck", "--version").start().waitFor() == 0;
        } catch (java.io.IOException e) {
            available = false;
        }
        assumeTrue(available, "shellcheck is not installed");
    }

    @Test
    void rejectsASyntaxError() {
        assertThrows(ShellCheckValidator.ShellCheckFailedException.class,
            () -> validator.validate("if then fi ("));
    }

    @Test
    void acceptsAScriptWithoutShebang() {
        assertDoesNotThrow(() -> validator.validate("echo started\n"));
    }

    @Test
    void warningsDoNotBlockASave() {
        // SC2086 (unquoted variable) is a warning, not an error.
        assertDoesNotThrow(() -> validator.validate("#!/bin/bash\nrm -f $1\n"));
    }
}
