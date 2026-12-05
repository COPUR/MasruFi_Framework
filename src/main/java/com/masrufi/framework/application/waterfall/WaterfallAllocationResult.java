package com.masrufi.framework.application.waterfall;

import com.masrufi.framework.domain.common.Money;
import java.time.Instant;

/**
 * Immutable ledger result of allocating a payment across fees, interest, and principal.
 */
public record WaterfallAllocationResult(
    String allocationId,
    String loanId,
    String payerId,
    Money paymentAmount,
    LateFeeAssessment lateFeeAssessment,
    Money totalFeesDueBeforePayment,
    Money interestDueBeforePayment,
    Money principalDueBeforePayment,
    Money feesApplied,
    Money interestApplied,
    Money principalApplied,
    Money unappliedExcess,
    Money remainingFeesDue,
    Money remainingInterestDue,
    Money remainingPrincipalDue,
    Money totalRemainingBalance,
    boolean partialPayment,
    PartialPaymentDisposition partialPaymentDisposition,
    RegulatoryComplianceReport compliance,
    String idempotencyKey,
    String fapiInteractionId,
    Instant processedAt
) {
}
