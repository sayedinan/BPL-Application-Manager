package com.bpl.orderapp.admin.audit;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/audit-logs")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('SYS_ADMIN') or hasRole('ADMIN')")
public class AuditLogController {

    private static final int MAX_PAGE_SIZE = 500;
    private static final Instant MIN_TS = Instant.parse("1970-01-01T00:00:00Z");
    private static final Instant MAX_TS = Instant.parse("9999-12-31T23:59:59Z");

    private final AuditLogReader auditLogReader;

    public AuditLogController(AuditLogReader auditLogReader) {
        this.auditLogReader = auditLogReader;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> getAuditLogs(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) Long applicationId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        // The audit_logs table is append-only and kept forever by design —
        // this cap only limits what a single API response can return, so
        // the UI (and any other client) can never pull back more than the
        // last MAX_PAGE_SIZE rows in one page, regardless of what `size`
        // a caller passes.
        size = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        page = Math.max(page, 0);

        Instant fromTs = parseOrNull(from, "from");
        Instant toTs = parseOrNull(to, "to");

        AuditLogReader.Page result = auditLogReader.find(fromTs, toTs, applicationId, page, size);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (AuditLog entry : result.items()) {
            rows.add(AuditRows.of(entry));
        }

        long total = result.total();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", rows);
        body.put("page", page);
        body.put("size", size);
        body.put("total", total);
        body.put("totalPages", (int) Math.ceil(total / (double) size));
        return ResponseEntity.ok(body);
    }

    private Instant parseOrNull(String iso, String paramName) {
        if (iso == null || iso.isBlank()) return null;
        try {
            Instant t = Instant.parse(iso);
            // Instants far outside any real audit entry overflow the epoch-millis
            // conversion further down and would surface as a 500.
            if (t.isBefore(MIN_TS) || t.isAfter(MAX_TS)) throw new DateTimeParseException("out of range", iso, 0);
            return t;
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    paramName + " must be an ISO-8601 instant, e.g. 2026-09-13T00:00:00Z, between years 1970 and 9999");
        }
    }
}
