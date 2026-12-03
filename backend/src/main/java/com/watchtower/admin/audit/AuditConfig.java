package com.watchtower.admin.audit;

import com.watchtower.admin.application.ApplicationRepository;
import com.watchtower.admin.ratelimit.ClientAddress;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Creates the one {@link AuditWriter} the application uses. */
@Configuration
class AuditConfig {

    @Bean
    AuditWriter auditWriter(
            AuditLogRepository auditLogRepository,
            ApplicationRepository applicationRepository,
            ClientAddress clientAddress,
            ApplicationEventPublisher events) {
        return new AuditWriter(auditLogRepository, applicationRepository, clientAddress, events);
    }
}
