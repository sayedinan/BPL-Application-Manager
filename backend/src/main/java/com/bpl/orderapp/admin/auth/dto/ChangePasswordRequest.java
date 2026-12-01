package com.bpl.orderapp.admin.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/auth/change-password}.
 *
 * <p>{@code username} must be sent but is ignored: the account changed is always the one of the session.
 * The rules here cover length and kinds of characters; {@code PasswordPolicy} adds the checks against
 * easily guessed passwords.
 */
public record ChangePasswordRequest(
        @NotBlank(message = "username must not be blank")
        @Size(max = 64, message = "username must be at most 64 characters")
        String username,

        @NotBlank(message = "oldPassword must not be blank")
        @Size(max = 256, message = "oldPassword must be at most 256 characters")
        String oldPassword,

        @NotBlank(message = "newPassword must not be blank")
        @Size(min = 8, max = 256, message = "newPassword must be at least 8 and at most 256 characters")
        @Pattern(
                regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).*$",
                message = "newPassword must include an uppercase letter, a lowercase letter, a number, and a symbol")
        String newPassword) {}
