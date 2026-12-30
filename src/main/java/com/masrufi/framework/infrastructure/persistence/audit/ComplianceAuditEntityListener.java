package com.masrufi.framework.infrastructure.persistence.audit;

import com.masrufi.framework.application.audit.SecretRedactor;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * RULE-SEC-10 JPA ORM compliance audit hook tracing entity mutations for GDPR, HIPAA, and SOC 2.
 */
public class ComplianceAuditEntityListener {

    private static final Logger AUDIT_LOG = LoggerFactory.getLogger("COMPLIANCE_AUDIT");

    @PrePersist
    public void onPrePersist(Object entity) {
        record("PERSIST", entity);
    }

    @PreUpdate
    public void onPreUpdate(Object entity) {
        record("UPDATE", entity);
    }

    @PreRemove
    public void onPreRemove(Object entity) {
        record("REMOVE", entity);
    }

    private void record(String operation, Object entity) {
        String entityType = entity == null ? "UNKNOWN" : entity.getClass().getSimpleName();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String rawActor = (authentication != null && authentication.getName() != null && !authentication.getName().isBlank())
                ? authentication.getName()
                : "system";
        String actor = SecretRedactor.redact(rawActor);
        AUDIT_LOG.info(
                "compliance_audit operation={} entity={} actor={} timestamp={}",
                operation,
                entityType,
                actor,
                Instant.now());
    }
}
