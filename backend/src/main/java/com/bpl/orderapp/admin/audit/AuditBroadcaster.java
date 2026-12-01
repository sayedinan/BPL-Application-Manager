package com.bpl.orderapp.admin.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends each new audit entry to {@code /topic/audit-log} (SPEC §5.2), only after
 * it is committed. WebSocketAccessInterceptor lets only admins join the topic.
 */
@Component
public class AuditBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(AuditBroadcaster.class);

    private final SimpMessagingTemplate template;

    public AuditBroadcaster(SimpMessagingTemplate template) {
        this.template = template;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onEntryWritten(AuditLog entry) {
        try {
            template.convertAndSend("/topic/audit-log", AuditEntryResponse.from(entry));
        } catch (RuntimeException e) {
            // The entry is saved; a viewer sees it on the next reload.
            log.warn("Could not send audit entry {} to live viewers", entry.getId(), e);
        }
    }
}
