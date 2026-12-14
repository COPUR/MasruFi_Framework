package com.masrufi.framework.application.service;

import com.masrufi.framework.domain.common.Money;

/**
 * Breakdown of a Sharia-compliant Qard Hassan repayment allocation.
 * Qard Hassan carries zero interest (riba) and zero contractual late fees:
 * funds are applied strictly to principal first, and any voluntary excess is recorded as hiba (gift).
 */
public record PaymentAllocation(
        Money principalApplied,
        Money voluntaryHiba,
        Money remainingBalanceAfterPayment
) {
}
