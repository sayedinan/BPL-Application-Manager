package com.bpl.orderapp.admin.common;

/**
 * The three roles (SPEC sections 1 and 2). What each may do is defined in {@code security/Rbac}.
 *
 * <p>These names are stored as text in {@code users.role}. The database does not check them, so this
 * enum is the only guard. Do not rename a value without migrating the stored rows.
 */
public enum Role {
    SYS_ADMIN,
    ADMIN,
    USER
}
