package com.masrufi.framework.infrastructure.persistence.audit;

import com.masrufi.framework.application.audit.SecurityAuditLogRecord;
import com.masrufi.framework.application.audit.SecurityAuditLogRepositoryPort;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * JPA adapter persisting FAPI 2.0 security audit log entries into {@code msf_security_audit_logs}.
 */
@Component
public class JpaSecurityAuditLogRepositoryAdapter implements SecurityAuditLogRepositoryPort {

    private final SecurityAuditLogSpringDataRepository repository;

    public JpaSecurityAuditLogRepositoryAdapter(SecurityAuditLogSpringDataRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    public SecurityAuditLogRecord saveAndFlush(SecurityAuditLogRecord record) {
        SecurityAuditLogJpaEntity saved = repository.saveAndFlush(new SecurityAuditLogJpaEntity(
            record.auditId(),
            record.eventType(),
            record.entityId(),
            record.actorId(),
            record.fapiInteractionId(),
            record.traceparent(),
            record.ipFingerprint(),
            record.ipPresent(),
            record.userAgent(),
            record.outcome(),
            record.detailSummary(),
            record.metadataJson(),
            record.occurredAt(),
            true
        ));
        return toRecord(saved);
    }

    @Override
    public List<SecurityAuditLogRecord> findByActorId(String actorId) {
        return repository.findByActorIdOrderByOccurredAtAsc(actorId).stream()
            .map(JpaSecurityAuditLogRepositoryAdapter::toRecord)
            .toList();
    }

    @Override
    public List<SecurityAuditLogRecord> findByEntityId(String entityId) {
        return repository.findByEntityIdOrderByOccurredAtAsc(entityId).stream()
            .map(JpaSecurityAuditLogRepositoryAdapter::toRecord)
            .toList();
    }

    @Override
    public List<SecurityAuditLogRecord> findByEventType(String eventType) {
        return repository.findByEventTypeOrderByOccurredAtAsc(eventType).stream()
            .map(JpaSecurityAuditLogRepositoryAdapter::toRecord)
            .toList();
    }

    @Override
    public List<SecurityAuditLogRecord> findAll() {
        return repository.findAllByOrderByOccurredAtAsc().stream()
            .map(JpaSecurityAuditLogRepositoryAdapter::toRecord)
            .toList();
    }

    private static SecurityAuditLogRecord toRecord(SecurityAuditLogJpaEntity entity) {
        return new SecurityAuditLogRecord(
            entity.getAuditId(),
            entity.getEventType(),
            entity.getEntityId(),
            entity.getActorId(),
            entity.getFapiInteractionId(),
            entity.getTraceparent(),
            entity.getIpFingerprint(),
            entity.isIpPresent(),
            entity.getUserAgent(),
            entity.getOutcome(),
            entity.getDetailSummary(),
            entity.getMetadataJson(),
            entity.getOccurredAt()
        );
    }
}
