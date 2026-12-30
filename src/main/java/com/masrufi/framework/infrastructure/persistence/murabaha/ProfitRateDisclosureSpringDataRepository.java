package com.masrufi.framework.infrastructure.persistence.murabaha;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProfitRateDisclosureSpringDataRepository extends JpaRepository<ProfitRateDisclosureJpaEntity, String> {
    Optional<ProfitRateDisclosureJpaEntity> findByCaseId(String caseId);
}
