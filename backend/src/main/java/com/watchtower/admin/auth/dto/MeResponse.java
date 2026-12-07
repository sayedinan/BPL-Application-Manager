package com.watchtower.admin.auth.dto;

import java.util.List;
import java.util.UUID;

/**
 * Answer to {@code GET /api/v1/auth/me}: who is signed in. The username comes from the session; the rest is
 * read from the database at each call.
 *
 * @param assignedApplicationIds the applications assigned to this account
 */
public record MeResponse(
        UUID id,
        String username,
        String role,
        boolean mustChangePassword,
        List<Long> assignedApplicationIds,
        String email,
        String phoneNumber) {}
