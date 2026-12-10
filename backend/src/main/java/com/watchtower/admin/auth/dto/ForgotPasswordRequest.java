package com.watchtower.admin.auth.dto;

import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/v1/auth/forgot-password}. Blank is allowed: the answer is the same for everything. */
public record ForgotPasswordRequest(@Size(max = 256) String usernameOrEmail) {}
