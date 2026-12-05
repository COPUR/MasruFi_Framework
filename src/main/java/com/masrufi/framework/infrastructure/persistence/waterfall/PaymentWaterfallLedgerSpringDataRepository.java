package com.masrufi.framework.infrastructure.persistence.waterfall;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentWaterfallLedgerSpringDataRepository
    extends JpaRepository<PaymentWaterfallLedgerJpaEntity, String> {

    List<PaymentWaterfallLedgerJpaEntity> findByLoanIdOrderByProcessedAtAsc(String loanId);
}
