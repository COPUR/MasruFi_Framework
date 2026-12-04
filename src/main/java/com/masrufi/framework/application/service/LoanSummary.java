package com.masrufi.framework.application.service;

import com.masrufi.framework.domain.common.Money;

import java.time.LocalDate;

/**
 * Immutable read model representing a Qard Hassan loan and its derived repayment status.
 */
public record LoanSummary(
        String loanId,
        String lenderId,
        String borrowerId,
        Money principalAmount,
        Money amountRepaid,
        Money remainingBalance,
        LocalDate repaymentDate,
        String purpose,
        LoanStatus status
) {
    public enum LoanStatus {
        ACTIVE,
        PAID_OFF,
        OVERPAID_WITH_HIBA
    }
}
