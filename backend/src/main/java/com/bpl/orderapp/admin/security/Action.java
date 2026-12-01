package com.bpl.orderapp.admin.security;

/**
 * Things a person may try to do. {@link Rbac} says which role may do which.
 *
 * <p><strong>Not every constant is enforced through this list.</strong> Endpoints for applications,
 * health and maintenance, and live topics, ask {@link AccessGuard} or {@link Rbac}. The user endpoints
 * and the audit log check roles with {@code @PreAuthorize} on the controller instead, so for those,
 * changing {@link Rbac} changes nothing. Check the controller.
 *
 * <p>To add an action: add it here, decide it for every role in {@link Rbac#canAccess} (the compiler
 * insists), and add its cases to {@code RbacTest}.
 */
public enum Action {

    /** Add an application. */
    CREATE_APPLICATION,

    /** Change an application: its address, SSH sign-in, scripts and other settings. */
    UPDATE_APPLICATION,

    /** Delete an application permanently. */
    DELETE_APPLICATION,

    /** See applications and their state. A User sees only assigned ones. */
    LIST_APPLICATIONS,

    /** Read an application's full settings, including its scripts and server. */
    ACCESS_APPLICATION,

    /** Start or stop an application. Maintenance windows use it too. A User needs the assignment. */
    CONTROL_APPLICATION,

    /** Create a user account. */
    CREATE_USER,

    /** Create an Admin or Sys.Admin account. */
    CREATE_ADMIN,

    /** Change a user's details, role or assignments. */
    UPDATE_USER,

    /** Delete a user account. Nobody may delete their own. */
    DELETE_USER,

    /** Give a User access to an application. */
    ASSIGN_APPLICATION,

    /** Read the audit log. */
    VIEW_AUDIT_LOG,

    /** Give another user a new temporary password. */
    RESET_PASSWORD,

    /** Change one's own password. */
    CHANGE_OWN_PASSWORD
}
