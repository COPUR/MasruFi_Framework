package com.masrufi.framework.application.service;

import com.masrufi.framework.domain.common.Money;

/**
 * Command payload for processing an idempotent, FAPI-correlated loan repayment via {@link PaymentService}.
 */
public record ProcessPaymentCommand(
        String loanId,
        String payerId,
        Money amount,
        String idempotencyKey,
        String fapiInteractionId,
        String paymentReference
) {
}
