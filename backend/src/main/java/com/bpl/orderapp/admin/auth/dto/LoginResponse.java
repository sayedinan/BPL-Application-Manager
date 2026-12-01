package com.bpl.orderapp.admin.auth.dto;

/**
 * Answer to a successful sign-in or password change. The assigned applications are not here: see
 * {@link MeResponse}.
 *
 * @param role               {@code SYS_ADMIN}, {@code ADMIN} or {@code USER}
 * @param mustChangePassword true if the user must change the password before doing anything else
 */
public record LoginResponse(java.util.UUID id, String username, String role, boolean mustChangePassword) {}
