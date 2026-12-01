package com.bpl.orderapp.admin.accountDeletion;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Nobody may delete their own account, whatever their role (SPEC section 2).
 *
 * <p>This is separate from {@code Rbac}: {@code Rbac} answers "may this role delete users at all?",
 * this class answers "is the caller trying to delete themselves?". Deleting a user needs both checks.
 * It does not look in the database or check that either account exists.
 */
public final class AccountDeletionGuard {

    private static final Logger log = LoggerFactory.getLogger(AccountDeletionGuard.class);

    private AccountDeletionGuard() {}

    /**
     * Call before deleting anything.
     *
     * @throws SelfDeleteForbiddenException if both IDs are the same account; the API answers 403 with
     *     {@code SELF_DELETE_FORBIDDEN}
     * @throws IllegalArgumentException if either ID is null
     */
    public static void assertCanDelete(UUID callerUserId, UUID targetUserId) {
        if (callerUserId == null) {
            throw new IllegalArgumentException("callerUserId must not be null");
        }
        if (targetUserId == null) {
            throw new IllegalArgumentException("targetUserId must not be null");
        }
        if (callerUserId.equals(targetUserId)) {
            // INFO, not WARN: a user mistake, not a system fault.
            log.info("Self-deletion rejected: caller id={} attempted to delete themselves", callerUserId);
            throw new SelfDeleteForbiddenException(callerUserId, targetUserId);
        }
    }
}
