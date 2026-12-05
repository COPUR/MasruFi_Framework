package com.masrufi.framework.application.waterfall;

import com.masrufi.framework.domain.common.Money;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Command payload for banking payment allocation waterfall execution (SEC-T38 / MSF-9).
 */
public record PaymentWaterfallCommand(
    String loanId,
    String payerId,
    Money paymentAmount,
    Money existingFeesDue,
    Money accruedInterestDue,
    Money principalDue,
    Money overdueInstallmentAmount,
    int daysPastDue,
    WaterfallAccountMode accountMode,
    boolean feeAuthorizedByAgreement,
    boolean activeValidationDispute,
    Integer servicingTransferDaysElapsed,
    LocalDate paymentReceivedDate,
    LocalDate creditedDate,
    BigDecimal contractPenaltyApr,
    String fapiInteractionId,
    String idempotencyKey,
    String paymentReference
) {
}
