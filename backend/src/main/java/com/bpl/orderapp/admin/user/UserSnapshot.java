package com.bpl.orderapp.admin.user;

import java.util.List;

/** What an account looked like before an update. */
record UserSnapshot(
        String username,
        String fullName,
        String role,
        String email,
        String phoneNumber,
        List<Long> assignedApplicationIds) {

    static UserSnapshot of(User user, List<Long> assignedApplicationIds) {
        return new UserSnapshot(
                user.getUsername(),
                user.getFullName(),
                user.getRole(),
                user.getEmail(),
                user.getPhoneNumber(),
                assignedApplicationIds);
    }
}
