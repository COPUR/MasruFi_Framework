package com.masrufi.framework.infrastructure.persistence.orchestration;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShariaProductOrchestrationSpringDataRepository
    extends JpaRepository<ShariaProductOrchestrationJpaEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM ShariaProductOrchestrationJpaEntity o WHERE o.orchestrationId = :orchestrationId")
    Optional<ShariaProductOrchestrationJpaEntity> findByOrchestrationIdForUpdate(
        @Param("orchestrationId") String orchestrationId
    );

    List<ShariaProductOrchestrationJpaEntity> findByCustomerIdOrderByCreatedAtDesc(String customerId);
}
