package com.bpl.orderapp.admin.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/auth/login}. The password must never be logged, stored or sent back.
 */
public record LoginRequest(
        @NotBlank(message = "username must not be blank")
        @Size(max = 64, message = "username must be at most 64 characters")
        @Pattern(
                regexp = "[^\\p{Cc}\\p{Zl}\\p{Zp}]*",
                message = "username must not contain control characters or line breaks")
        String username,

        @NotBlank(message = "password must not be blank")
        @Size(max = 256, message = "password must be at most 256 characters")
        String password,

        Boolean rememberMe) {
    // Keeps existing 2-arg callers (AuthControllerTest) compiling.
    public LoginRequest(String username, String password) {
        this(username, password, null);
    }

    public boolean remember() {
        return Boolean.TRUE.equals(rememberMe);
    }
}
