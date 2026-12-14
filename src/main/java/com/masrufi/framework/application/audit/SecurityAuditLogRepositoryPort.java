package com.masrufi.framework.application.audit;

import java.util.List;

/**
 * Hexagonal persistence port for durable FAPI 2.0 security audit records.
 */
public interface SecurityAuditLogRepositoryPort {

    SecurityAuditLogRecord saveAndFlush(SecurityAuditLogRecord record);

    List<SecurityAuditLogRecord> findByActorId(String actorId);

    List<SecurityAuditLogRecord> findByEntityId(String entityId);

    List<SecurityAuditLogRecord> findByEventType(String eventType);

    List<SecurityAuditLogRecord> findAll();
}
