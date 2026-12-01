package com.bpl.orderapp.admin.websocket;

import com.bpl.orderapp.admin.common.Role;
import com.bpl.orderapp.admin.security.Action;
import com.bpl.orderapp.admin.security.Rbac;
import com.bpl.orderapp.admin.user.User;
import com.bpl.orderapp.admin.user.UserApplicationAssignmentRepository;
import com.bpl.orderapp.admin.user.UserRepository;
import java.util.List;
import org.springframework.messaging.MessageDeliveryException;

/**
 * Who may follow which live topic. The audit log is for Admins and Sys.Admins, and a User may follow
 * only assigned applications. This matches the REST API, but the log and audit checks here are separate
 * copies that do not use {@link Rbac}: change them together with the endpoints.
 *
 * <p>These checks run only when a browser subscribes. When access ends later, {@link LiveSocketRegistry}
 * closes the connection, so the browser has to subscribe, and be checked, again.
 *
 * <p>The role and assignments are read from the database each time. Every refusal is a
 * {@link MessageDeliveryException}.
 */
final class TopicAccess {

    private final UserRepository userRepository;
    private final UserApplicationAssignmentRepository assignmentRepository;

    TopicAccess(UserRepository userRepository, UserApplicationAssignmentRepository assignmentRepository) {
        this.userRepository = userRepository;
        this.assignmentRepository = assignmentRepository;
    }

    Role roleOf(String username) {
        return Role.valueOf(user(username).getRole());
    }

    void requireAuditLog(Role role) {
        if (role != Role.SYS_ADMIN && role != Role.ADMIN) {
            throw new MessageDeliveryException("Not authorized for audit log");
        }
    }

    /** The application ID written at the end of a topic name. */
    static Long applicationId(String idPart) {
        try {
            return Long.valueOf(idPart);
        } catch (NumberFormatException e) {
            throw new MessageDeliveryException("Invalid application id");
        }
    }

    /** For an application's log lines. */
    void requireLogs(Long applicationId, Role role, String username) {
        if (role != Role.SYS_ADMIN && role != Role.ADMIN) {
            if (!assignedTo(username).contains(applicationId)) {
                throw new MessageDeliveryException("Not authorized for this application's logs");
            }
        }
    }

    /** For an application's health and online/offline updates, decided by {@link Rbac}. */
    void requireApplicationUpdates(Long applicationId, Role role, String username) {
        if (!Rbac.canAccess(role, Action.LIST_APPLICATIONS)) {
            throw new MessageDeliveryException("Not authorized for application updates");
        }
        List<Long> assigned = role == Role.USER ? assignedTo(username) : List.of();
        if (!Rbac.canAccessApplication(role, assigned, applicationId)) {
            throw new MessageDeliveryException("Not authorized for this application");
        }
    }

    private List<Long> assignedTo(String username) {
        return assignmentRepository.findApplicationIdsByUserId(user(username).getId());
    }

    private User user(String username) {
        return userRepository
                .findByUsername(username)
                .orElseThrow(() -> new MessageDeliveryException("User not found or deleted"));
    }
}
