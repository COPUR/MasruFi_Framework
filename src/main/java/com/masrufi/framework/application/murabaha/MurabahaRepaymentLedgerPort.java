package com.masrufi.framework.application.murabaha;

import java.time.Instant;

/**
 * Port for persisting riba-free Murabaha instalment payments and segregated late-charge charity donations.
 */
public interface MurabahaRepaymentLedgerPort {

    void recordPayment(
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
    );
}
