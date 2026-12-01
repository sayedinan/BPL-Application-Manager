package com.bpl.orderapp.admin.security;

import com.bpl.orderapp.admin.common.Role;
import java.util.Collection;

/**
 * The permission table: which role may do which {@link Action}. No database and no Spring, so it is easy
 * to test.
 *
 * <p>There are two questions. {@link #canAccess} asks whether a role may do something at all.
 * {@link #canAccessApplication} asks whether it may do it to one particular application. Most callers use
 * {@link AccessGuard}, which asks both and looks up the facts needed.
 *
 * <p>Rules about <em>which account</em> is acted on are elsewhere: nobody deletes themselves
 * ({@code AccountDeletionGuard}), and the limits on what an Admin may do to Admin and Sys.Admin accounts
 * are in the {@code user} package. Some endpoints use {@code @PreAuthorize} instead of this table (see
 * {@link Action}).
 */
public final class Rbac {

    private Rbac() {}

    /**
     * May this role do the action at all?
     *
     * @throws IllegalArgumentException if either argument is null
     */
    public static boolean canAccess(Role role, Action action) {
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        if (action == null) {
            throw new IllegalArgumentException("action must not be null");
        }
        switch (role) {
            case SYS_ADMIN:
                return true;

            case ADMIN:
                return switch (action) {
                    case CREATE_APPLICATION, UPDATE_APPLICATION, DELETE_APPLICATION, ACCESS_APPLICATION -> false;
                    case CONTROL_APPLICATION, LIST_APPLICATIONS -> true;
                    case CREATE_USER, UPDATE_USER, DELETE_USER, ASSIGN_APPLICATION -> true;
                    case CREATE_ADMIN -> false;
                    case VIEW_AUDIT_LOG -> true;
                    case RESET_PASSWORD, CHANGE_OWN_PASSWORD -> true;
                };

            case USER:
                return switch (action) {
                    case CREATE_APPLICATION, UPDATE_APPLICATION, DELETE_APPLICATION, ACCESS_APPLICATION -> false;
                    case LIST_APPLICATIONS -> true;
                    case CONTROL_APPLICATION -> true;
                    case CREATE_USER, UPDATE_USER, DELETE_USER, ASSIGN_APPLICATION, CREATE_ADMIN -> false;
                    case VIEW_AUDIT_LOG -> false;
                    case RESET_PASSWORD -> false;
                    case CHANGE_OWN_PASSWORD -> true;
                };

            default:
                throw new IllegalStateException("Unhandled role: " + role);
        }
    }

    /**
     * May this role reach this application? Admins and Sys.Admins reach all; a User only assigned ones.
     *
     * @param assignedApplicationIds used only for a User; pass an empty list otherwise, never null
     * @throws IllegalArgumentException if any argument is null
     */
    public static boolean canAccessApplication(Role role, Collection<Long> assignedApplicationIds, Long applicationId) {
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        if (assignedApplicationIds == null) {
            throw new IllegalArgumentException(
                    "assignedApplicationIds must not be null (use an empty list if unknown)");
        }
        if (applicationId == null) {
            throw new IllegalArgumentException("applicationId must not be null");
        }
        switch (role) {
            case SYS_ADMIN:
            case ADMIN:
                return true;
            case USER:
                return assignedApplicationIds.contains(applicationId);
            default:
                throw new IllegalStateException("Unhandled role: " + role);
        }
    }
}
