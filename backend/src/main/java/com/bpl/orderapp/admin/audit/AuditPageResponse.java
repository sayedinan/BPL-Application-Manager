package com.bpl.orderapp.admin.audit;

import java.util.List;

/**
 * One page of the audit log, newest first.
 *
 * @param page counted from 0
 * @param total how many entries match the filters, on all pages together
 */
record AuditPageResponse(List<AuditEntryResponse> items, int page, int size, long total, int totalPages) {

    static AuditPageResponse of(AuditLogReader.Page found, int page, int size) {
        return new AuditPageResponse(
                found.items().stream().map(AuditEntryResponse::from).toList(), page, size, found.total(), (int)
                        Math.ceil(found.total() / (double) size));
    }
}
