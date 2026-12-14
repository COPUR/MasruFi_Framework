package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.application.murabaha.MurabahaRepaymentLedgerPort;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class JpaMurabahaRepaymentLedgerAdapter implements MurabahaRepaymentLedgerPort {

    private final MurabahaPaymentSpringDataRepository paymentRepository;
    private final CharityDonationSpringDataRepository charityRepository;

    public JpaMurabahaRepaymentLedgerAdapter(
        MurabahaPaymentSpringDataRepository paymentRepository,
        CharityDonationSpringDataRepository charityRepository
    ) {
        this.paymentRepository = paymentRepository;
        this.charityRepository = charityRepository;
    }

    @Override
    public void recordPayment(
        String paymentId,
        String caseId,
        String customerId,
        int installmentNumber,
        long amountDueMinor,
        long amountPaidMinor,
        int daysLate,
        long lateChargeMinor,
        long charityDonationMinor,
        long servicerIncomeMinor,
        long interestAccruedMinor,
        String currency,
        String idempotencyKey,
        Instant paidAt
    ) {
        paymentRepository.saveAndFlush(new MurabahaPaymentJpaEntity(
            paymentId,
            caseId,
            installmentNumber,
            amountDueMinor,
            amountPaidMinor,
            daysLate,
            lateChargeMinor,
            charityDonationMinor,
            servicerIncomeMinor,
            interestAccruedMinor,
            currency,
            idempotencyKey,
            paidAt
        ));
        if (charityDonationMinor > 0L) {
            charityRepository.saveAndFlush(new CharityDonationJpaEntity(
                "don-" + UUID.randomUUID().toString().substring(0, 12),
                paymentId,
                caseId,
                customerId,
                charityDonationMinor,
                currency,
                "SHARIA-CHARITY-POOL",
                "SEGREGATED",
                paidAt
            ));
        }
    }
}
