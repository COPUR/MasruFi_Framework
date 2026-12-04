package com.masrufi.framework.application.service;

import com.masrufi.framework.domain.common.Money;
import com.masrufi.framework.domain.qardhassan.QardHassanLoan;

import java.time.LocalDate;

/**
 * Command payload for creating a Sharia-compliant Qard Hassan loan via {@link LoanService}.
 */
public record CreateLoanCommand(
        String lenderId,
        String borrowerId,
        QardHassanLoan.Asset asset,
        Money principalAmount,
        LocalDate repaymentDate,
        String purpose,
        String fapiInteractionId
) {
}
