package com.masrufi.framework.infrastructure.persistence.audit;

import com.masrufi.framework.application.audit.SecretRedactor;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Persistable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * RULE-SEC-10 JPA ORM compliance audit hook tracing entity mutations for GDPR, HIPAA, and SOC 2.
 */
public class ComplianceAuditEntityListener {

    private static final Logger AUDIT_LOG = LoggerFactory.getLogger("COMPLIANCE_AUDIT");
    private static final int MAX_AUDIT_FIELD_LENGTH = 128;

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
        String entityId = resolveEntityId(entity);
        String actor = resolveActor();
        AUDIT_LOG.info(
            "compliance_audit operation={} entity={} entityId={} actor={} timestamp={}",
            operation,
            entityType,
            entityId,
            actor,
            Instant.now()
        );
    }

    private static String resolveActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null) {
            return "system";
        }
        String sanitized = SecretRedactor.sanitizeAndRedact(authentication.getName(), MAX_AUDIT_FIELD_LENGTH);
        return sanitized.isEmpty() ? "system" : sanitized;
    }

    private static String resolveEntityId(Object entity) {
        if (entity instanceof Persistable<?> persistable && persistable.getId() != null) {
            String sanitized = SecretRedactor.sanitizeAndRedact(
                String.valueOf(persistable.getId()),
                MAX_AUDIT_FIELD_LENGTH
            );
            return sanitized.isEmpty() ? "none" : sanitized;
        }
        return "none";
    }
}
