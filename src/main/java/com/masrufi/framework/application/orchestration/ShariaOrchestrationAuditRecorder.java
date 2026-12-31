package com.masrufi.framework.application.orchestration;

import com.masrufi.framework.application.audit.AuditService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Separate Spring bean ensuring DENIED Sharia orchestration audit trails commit in
 * {@code REQUIRES_NEW} transactions even when the enclosing business transaction rolls back.
 */
@Component
public class ShariaOrchestrationAuditRecorder {

    public static final String EVENT_ORCHESTRATION_AUDIT = "evt.msf.orchestration.audit.v1";
    public static final String CE_SOURCE = "urn:masrufi:msf:product-orchestration";

    private final AuditService auditService;

    public ShariaOrchestrationAuditRecorder(AuditService auditService) {
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDenied(
        String action,
        String entityId,
        String actorId,
        String mandateId,
        String fapiInteractionId,
        String traceparent,
        String reason,
        Map<String, Object> extraFields
    ) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (extraFields != null) {
            metadata.putAll(extraFields);
        }
        metadata.put("productFamily", "MSF");
        auditService.recordUnifiedAudit(
            EVENT_ORCHESTRATION_AUDIT,
            CE_SOURCE,
            mandateId == null || mandateId.isBlank() ? "msf-orchestration" : mandateId,
            action,
            entityId == null || entityId.isBlank() ? "msf-orchestration" : entityId,
            actorId,
            null,
            fapiInteractionId,
            null,
            traceparent,
            AuditService.OUTCOME_DENIED,
            reason,
            metadata
        );
    }

    @Transactional
    public void recordAllowed(
        String action,
        String entityId,
        String actorId,
        String mandateId,
        String fapiInteractionId,
        String traceparent,
        String summary,
        Map<String, Object> extraFields
    ) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (extraFields != null) {
            metadata.putAll(extraFields);
        }
        metadata.put("productFamily", "MSF");
        auditService.recordUnifiedAudit(
            EVENT_ORCHESTRATION_AUDIT,
            CE_SOURCE,
            mandateId == null || mandateId.isBlank() ? "msf-orchestration" : mandateId,
            action,
            entityId,
            actorId,
            null,
            fapiInteractionId,
            null,
            traceparent,
            AuditService.OUTCOME_ALLOWED,
            summary,
            metadata
        );
    }
}
