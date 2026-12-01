package com.bpl.orderapp.admin.user;

import com.bpl.orderapp.admin.application.ApplicationRepository;
import com.bpl.orderapp.admin.user.dto.UpdateUserRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Describes an account update for the audit log: the old and new value of each thing that changed, and
 * the applications that were added or removed, written as {@code id:name}. Empty if nothing changed.
 */
final class UserUpdateAuditDetail {

    private final ApplicationRepository applicationRepository;

    UserUpdateAuditDetail(ApplicationRepository applicationRepository) {
        this.applicationRepository = applicationRepository;
    }

    Map<String, Object> describe(UpdateUserRequest req, UserSnapshot before) {
        Map<String, Object> detail = new HashMap<>();
        putIfChanged(detail, "Role", before.role(), req.role());
        putIfChanged(detail, "Email", before.email(), req.email());
        putIfChanged(detail, "PhoneNumber", before.phoneNumber(), req.phoneNumber());
        putIfChanged(detail, "Username", before.username(), req.username());
        putIfChanged(
                detail,
                "FullName",
                before.fullName(),
                req.fullName() == null ? null : req.fullName().trim());

        if (req.assignedApplicationIds() != null) {
            Set<Long> oldIds = new HashSet<>(before.assignedApplicationIds());
            Set<Long> newIds = new HashSet<>(req.assignedApplicationIds());
            putApplications(detail, "assignedApplications", without(newIds, oldIds));
            putApplications(detail, "unassignedApplications", without(oldIds, newIds));
        }
        return detail;
    }

    /** {@code newValue} is null when the request left this field alone. A missing old value counts as empty. */
    private static void putIfChanged(Map<String, Object> detail, String field, String oldValue, String newValue) {
        String old = Objects.requireNonNullElse(oldValue, "");
        if (newValue != null && !newValue.equals(old)) {
            detail.put("old" + field, old);
            detail.put("new" + field, newValue);
        }
    }

    private static Set<Long> without(Set<Long> ids, Set<Long> others) {
        Set<Long> result = new HashSet<>(ids);
        result.removeAll(others);
        return result;
    }

    private void putApplications(Map<String, Object> detail, String key, Set<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        List<String> names = new ArrayList<>();
        for (Long id : ids) {
            names.add(id + ":" + applicationRepository.findNameById(id).orElse("unknown"));
        }
        detail.put(key, names);
    }
}
