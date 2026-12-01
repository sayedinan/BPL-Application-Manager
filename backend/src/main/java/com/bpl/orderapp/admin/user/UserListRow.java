package com.bpl.orderapp.admin.user;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One user as the user list sends it. It has no password hash. Empty values are sent as {@code null}.
 *
 * <p>The mix of {@code snake_case} and {@code camelCase} names is what the web app expects.
 *
 * @param online whether the user has a live connection open right now
 */
record UserListRow(
        UUID id,
        String username,
        @JsonProperty("full_name") String fullName,
        String role,
        String email,
        @JsonProperty("phone_number") String phoneNumber,
        @JsonProperty("must_change_password") boolean mustChangePassword,
        @JsonProperty("created_at") Instant createdAt,
        List<Long> assignedApplicationIds,
        boolean online) {

    static UserListRow of(User user, List<Long> assignedApplicationIds, boolean online) {
        return new UserListRow(
                user.getId(),
                user.getUsername(),
                user.getFullName(),
                user.getRole(),
                user.getEmail(),
                user.getPhoneNumber(),
                user.isMustChangePassword(),
                user.getCreatedAt(),
                assignedApplicationIds,
                online);
    }
}
