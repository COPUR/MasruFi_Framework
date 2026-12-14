package com.masrufi.framework.application.service;

import com.masrufi.framework.domain.common.Money;

import java.time.Instant;

/**
 * Immutable banking receipt produced when a repayment is processed through {@link PaymentService}.
 */
public record PaymentReceipt(
        String paymentId,
        String loanId,
        String payerId,
        Money amount,
        PaymentAllocation allocation,
        String idempotencyKey,
        String fapiInteractionId,
        String paymentReference,
        PaymentStatus status,
        Instant processedAt
) {
    public enum PaymentStatus {
        COMPLETED
    }
}
