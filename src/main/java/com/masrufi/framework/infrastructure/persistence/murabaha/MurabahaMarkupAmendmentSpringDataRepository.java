package com.masrufi.framework.infrastructure.persistence.murabaha;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MurabahaMarkupAmendmentSpringDataRepository
    extends JpaRepository<MurabahaMarkupAmendmentJpaEntity, String> {

    List<MurabahaMarkupAmendmentJpaEntity> findByCaseIdOrderByAmendedAtAsc(String caseId);
}
