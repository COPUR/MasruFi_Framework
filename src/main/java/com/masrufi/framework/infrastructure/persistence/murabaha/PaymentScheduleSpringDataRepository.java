package com.masrufi.framework.infrastructure.persistence.murabaha;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentScheduleSpringDataRepository extends JpaRepository<PaymentScheduleJpaEntity, String> {
    Optional<PaymentScheduleJpaEntity> findByCaseId(String caseId);
}
