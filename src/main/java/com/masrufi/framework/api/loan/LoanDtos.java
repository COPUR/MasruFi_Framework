package com.masrufi.framework.api.loan;

import com.masrufi.framework.application.service.LoanSummary;
import com.masrufi.framework.application.service.PaymentAllocation;
import com.masrufi.framework.application.service.PaymentReceipt;
import com.masrufi.framework.domain.common.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Immutable DTOs for the FAPI 2.0 + DPoP secured hexagonal Qard Hassan loan API.
 */
public final class LoanDtos {

    private LoanDtos() {}

    public record LoanAssetDto(
        @NotBlank @Size(max = 64) String type,
        @NotBlank @Size(max = 32) String ticker,
        @NotNull @DecimalMin(value = "0.01") BigDecimal quantity
    ) {}

    public record CreateLoanRequest(
        @NotBlank @Size(max = 64) String lenderId,
        @NotBlank @Size(max = 64) String borrowerId,
        @Valid @NotNull LoanAssetDto asset,
        @NotNull @DecimalMin(value = "0.01") BigDecimal principalAmount,
        @NotBlank @Size(min = 3, max = 3) String currency,
        @NotNull LocalDate repaymentDate,
        @NotBlank @Size(max = 255) String purpose
    ) {}

    public record MoneyDto(BigDecimal amount, String currency) {
        public static MoneyDto from(Money money) {
            return new MoneyDto(money.getAmount(), money.getCurrency());
        }
    }

    public record LoanSummaryResponse(
        String loanId,
        String lenderId,
        String borrowerId,
        MoneyDto principalAmount,
        MoneyDto amountRepaid,
        MoneyDto remainingBalance,
        LocalDate repaymentDate,
        String purpose,
        LoanSummary.LoanStatus status
    ) {
        public static LoanSummaryResponse from(LoanSummary summary) {
            return new LoanSummaryResponse(
                summary.loanId(),
                summary.lenderId(),
                summary.borrowerId(),
                MoneyDto.from(summary.principalAmount()),
                MoneyDto.from(summary.amountRepaid()),
                MoneyDto.from(summary.remainingBalance()),
                summary.repaymentDate(),
                summary.purpose(),
                summary.status()
            );
        }
    }

    public record ProcessLoanPaymentRequest(
        @NotBlank @Size(max = 64) String payerId,
        @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
        @NotBlank @Size(min = 3, max = 3) String currency,
        @Size(max = 128) String paymentReference
    ) {}

    public record PaymentAllocationDto(
        MoneyDto principalApplied,
        MoneyDto voluntaryHiba,
        MoneyDto remainingBalanceAfterPayment
    ) {
        public static PaymentAllocationDto from(PaymentAllocation allocation) {
            return new PaymentAllocationDto(
                MoneyDto.from(allocation.principalApplied()),
                MoneyDto.from(allocation.voluntaryHiba()),
                MoneyDto.from(allocation.remainingBalanceAfterPayment())
            );
        }
    }

    public record LoanPaymentReceiptResponse(
        String paymentId,
        String loanId,
        String payerId,
        MoneyDto amount,
        PaymentAllocationDto allocation,
        String idempotencyKey,
        String fapiInteractionId,
        String paymentReference,
        PaymentReceipt.PaymentStatus status,
        Instant processedAt
    ) {
        public static LoanPaymentReceiptResponse from(PaymentReceipt receipt) {
            return new LoanPaymentReceiptResponse(
                receipt.paymentId(),
                receipt.loanId(),
                receipt.payerId(),
                MoneyDto.from(receipt.amount()),
                PaymentAllocationDto.from(receipt.allocation()),
                receipt.idempotencyKey(),
                receipt.fapiInteractionId(),
                receipt.paymentReference(),
                receipt.status(),
                receipt.processedAt()
            );
        }
    }
}
