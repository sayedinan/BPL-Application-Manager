package com.watchtower.admin.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/v1/auth/reset-password}. Neither field may be logged or audited. */
public record ResetPasswordRequest(
        @NotBlank(message = "token must not be blank") @Size(max = 256, message = "token is too long")
        String token,

        @NotBlank(message = "newPassword must not be blank")
        @Size(max = 256, message = "newPassword must be at most 256 characters")
        String newPassword) {}
