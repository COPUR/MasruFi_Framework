package com.masrufi.framework.infrastructure.persistence.murabaha;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MurabahaCaseSpringDataRepository extends JpaRepository<MurabahaFinancingCaseJpaEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from MurabahaFinancingCaseJpaEntity c where c.caseId = :caseId")
    Optional<MurabahaFinancingCaseJpaEntity> findByIdForUpdate(@Param("caseId") String caseId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from MurabahaFinancingCaseJpaEntity c where c.mandateId = :mandateId")
    List<MurabahaFinancingCaseJpaEntity> findByMandateIdForUpdate(@Param("mandateId") String mandateId);
}
