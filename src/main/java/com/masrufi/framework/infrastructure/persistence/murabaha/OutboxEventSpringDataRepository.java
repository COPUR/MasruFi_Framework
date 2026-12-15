package com.masrufi.framework.infrastructure.persistence.murabaha;

import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxEventSpringDataRepository extends JpaRepository<OutboxEventJpaEntity, String> {

    List<OutboxEventJpaEntity> findByPartitionKeyOrderByCeTimeAsc(String partitionKey, Pageable pageable);

    List<OutboxEventJpaEntity> findAllByOrderByCeTimeAsc(Pageable pageable);

    List<OutboxEventJpaEntity> findByMandateIdInOrderByCeTimeAsc(Collection<String> mandateIds, Pageable pageable);
}
