package com.bpl.orderapp.admin.application;

import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.common.NotFoundException;
import com.bpl.orderapp.admin.security.AccessGuard;
import com.bpl.orderapp.admin.security.Action;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/applications/{id}/group")
public class ApplicationGroupController {

    private static final Logger log = LoggerFactory.getLogger(ApplicationGroupController.class);
    private static final int MAX_GROUP_LENGTH = 60;

    private final AccessGuard accessGuard;
    private final AuditWriter auditWriter;
    private final ApplicationRepository applicationRepository;

    public ApplicationGroupController(
            AccessGuard accessGuard, AuditWriter auditWriter, ApplicationRepository applicationRepository) {
        this.accessGuard = accessGuard;
        this.auditWriter = auditWriter;
        this.applicationRepository = applicationRepository;
    }

    /** groupName is read as any JSON value so a number or object is refused instead of turned into text. */
    public record GroupRequest(Object groupName) {}

    @PutMapping
    public ResponseEntity<Void> setGroup(
            @PathVariable Long id, @RequestBody GroupRequest req, HttpServletRequest httpRequest) {
        AccessGuard.Caller caller = accessGuard.require(Action.UPDATE_APPLICATION);
        Application app = applicationRepository.findById(id).orElseThrow(NotFoundException::new);
        String appName = app.getName();
        if (req.groupName() != null && !(req.groupName() instanceof String)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "groupName must be text");
        }
        String group = cleanGroup((String) req.groupName());

        app.setGroupName(group);
        applicationRepository.save(app);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("change", "group");
        detail.put("group", group);
        try {
            auditWriter.write(
                    "UPDATE_APPLICATION",
                    caller.username(),
                    caller.role().name(),
                    id,
                    appName,
                    null,
                    detail,
                    "SUCCESS",
                    httpRequest);
        } catch (Exception e) {
            log.warn("Audit write failed for group change (application id={})", id, e);
        }
        return ResponseEntity.ok().build();
    }

    private static String cleanGroup(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String group = raw.trim();
        if (group.length() > MAX_GROUP_LENGTH) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "groupName must be at most " + MAX_GROUP_LENGTH + " characters");
        }
        for (int i = 0; i < group.length(); i++) {
            if (Character.isISOControl(group.charAt(i))) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "groupName must not contain control characters or line breaks");
            }
        }
        return group;
    }
}
