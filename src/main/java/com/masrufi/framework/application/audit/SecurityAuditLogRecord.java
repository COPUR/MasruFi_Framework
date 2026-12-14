package com.masrufi.framework.application.audit;

import java.time.Instant;

/**
 * Immutable persisted security audit log record backed by {@code msf_security_audit_logs}.
 */
public record SecurityAuditLogRecord(
    String auditId,
    String eventType,
    String entityId,
    String actorId,
    String fapiInteractionId,
    String traceparent,
    String ipFingerprint,
    boolean ipPresent,
    String userAgent,
    String outcome,
    String detailSummary,
    String metadataJson,
    Instant occurredAt
) {}
