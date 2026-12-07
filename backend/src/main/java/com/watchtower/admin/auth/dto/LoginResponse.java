package com.watchtower.admin.auth.dto;

import java.util.UUID;

/**
 * Answer to a successful sign-in or password change. The assigned applications are not here: see
 * {@link MeResponse}.
 *
 * @param role               {@code SYS_ADMIN}, {@code ADMIN} or {@code USER}
 * @param mustChangePassword true if the user must change the password before doing anything else
 */
public record LoginResponse(UUID id, String username, String role, boolean mustChangePassword) {}
