package com.masrufi.framework.infrastructure.persistence.audit;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SecurityAuditLogSpringDataRepository extends JpaRepository<SecurityAuditLogJpaEntity, String> {

    List<SecurityAuditLogJpaEntity> findByActorIdOrderByOccurredAtAsc(String actorId);

    List<SecurityAuditLogJpaEntity> findByEntityIdOrderByOccurredAtAsc(String entityId);

    List<SecurityAuditLogJpaEntity> findByEventTypeOrderByOccurredAtAsc(String eventType);

    List<SecurityAuditLogJpaEntity> findAllByOrderByOccurredAtAsc();
}
