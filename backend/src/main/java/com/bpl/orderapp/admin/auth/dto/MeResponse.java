package com.bpl.orderapp.admin.auth.dto;

import java.util.List;

/**
 * Answer to {@code GET /api/v1/auth/me}: who is signed in. The username comes from the session; the rest is
 * read from the database at each call.
 *
 * @param assignedApplicationIds the applications assigned to this account
 */
public record MeResponse(
        java.util.UUID id,
        String username,
        String role,
        boolean mustChangePassword,
        List<Long> assignedApplicationIds,
        String email,
        String phoneNumber) {}
