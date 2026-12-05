package com.masrufi.framework.application.waterfall;

import com.masrufi.framework.domain.common.Money;

/**
 * Result of late fee assessment and penalty computation with regulatory safeguard indicators.
 */
public record LateFeeAssessment(
    Money assessedLateFee,
    Money penaltyCharge,
    boolean gracePeriodApplied,
    boolean respaTransferSafeHarborApplied,
    boolean fdcpaDisputeFreezeApplied,
    boolean charityRouted,
    String assessmentReason
) {
}
