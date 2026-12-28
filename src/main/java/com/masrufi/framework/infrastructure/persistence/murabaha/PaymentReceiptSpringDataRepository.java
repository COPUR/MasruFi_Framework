package com.masrufi.framework.infrastructure.persistence.murabaha;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentReceiptSpringDataRepository extends JpaRepository<PaymentReceiptJpaEntity, String> {
    Optional<PaymentReceiptJpaEntity> findByCaseIdAndInstallmentNumber(String caseId, int installmentNumber);
}
