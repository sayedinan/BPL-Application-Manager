package com.watchtower.admin.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/v1/auth/reset-password}. Neither field may be logged or audited. */
public record ResetPasswordRequest(
        @NotBlank(message = "token must not be blank") @Size(max = 256, message = "token is too long")
        String token,

        @NotBlank(message = "newPassword must not be blank")
        @Size(min = 8, max = 256, message = "newPassword must be at least 8 and at most 256 characters")
        @Pattern(
                regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).*$",
                message = "newPassword must include an uppercase letter, a lowercase letter, a number, and a symbol")
        String newPassword) {}
