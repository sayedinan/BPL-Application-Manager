package com.bpl.orderapp.admin.accountDeletion;

import java.util.UUID;

/**
 * A user tried to delete their own account. {@code GlobalExceptionHandler} turns this into HTTP 403
 * with the code {@code SELF_DELETE_FORBIDDEN}. See {@link AccountDeletionGuard}.
 */
public class SelfDeleteForbiddenException extends RuntimeException {

    public SelfDeleteForbiddenException(UUID callerUserId, UUID targetUserId) {
        super("Self-deletion is forbidden (caller id=" + callerUserId + ", target id=" + targetUserId + ")");
    }
}
