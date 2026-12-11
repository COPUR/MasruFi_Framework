package com.masrufi.framework.api.loan;

import com.masrufi.framework.application.service.LoanSummary;
import com.masrufi.framework.application.service.PaymentAllocation;
import com.masrufi.framework.application.service.PaymentReceipt;
import com.masrufi.framework.application.waterfall.LateFeeAssessment;
import com.masrufi.framework.application.waterfall.PartialPaymentDisposition;
import com.masrufi.framework.application.waterfall.PaymentWaterfallCommand;
import com.masrufi.framework.application.waterfall.RegulatoryComplianceReport;
import com.masrufi.framework.application.waterfall.WaterfallAccountMode;
import com.masrufi.framework.application.waterfall.WaterfallAllocationResult;
import com.masrufi.framework.domain.common.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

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

    public record ProcessWaterfallPaymentRequest(
        @NotBlank @Size(max = 64) String payerId,
        @NotNull @DecimalMin(value = "0.01") BigDecimal paymentAmount,
        @NotBlank @Size(min = 3, max = 3) String currency,
        @NotNull @DecimalMin(value = "0.00") BigDecimal existingFeesDue,
        @NotNull @DecimalMin(value = "0.00") BigDecimal accruedInterestDue,
        @NotNull @DecimalMin(value = "0.00") BigDecimal principalDue,
        @NotNull @DecimalMin(value = "0.00") BigDecimal overdueInstallmentAmount,
        @NotNull @Min(0) Integer daysPastDue,
        @NotNull WaterfallAccountMode accountMode,
        @NotNull Boolean feeAuthorizedByAgreement,
        @NotNull Boolean activeValidationDispute,
        @Min(0) Integer servicingTransferDaysElapsed,
        @NotNull LocalDate paymentReceivedDate,
        @NotNull LocalDate creditedDate,
        @DecimalMin(value = "0.00") BigDecimal contractPenaltyApr,
        @Size(max = 128) String paymentReference
    ) {
        public PaymentWaterfallCommand toCommand(String loanId, String fapiInteractionId, String idempotencyKey) {
            String normalizedCurrency = currency.trim().toUpperCase(Locale.ROOT);
            String normalizedReference = paymentReference == null || paymentReference.isBlank()
                ? null
                : paymentReference.trim();
            return new PaymentWaterfallCommand(
                loanId.trim(),
                payerId.trim(),
                new Money(paymentAmount, normalizedCurrency),
                new Money(existingFeesDue, normalizedCurrency),
                new Money(accruedInterestDue, normalizedCurrency),
                new Money(principalDue, normalizedCurrency),
                new Money(overdueInstallmentAmount, normalizedCurrency),
                daysPastDue,
                accountMode,
                feeAuthorizedByAgreement,
                activeValidationDispute,
                servicingTransferDaysElapsed,
                paymentReceivedDate,
                creditedDate,
                contractPenaltyApr,
                fapiInteractionId.trim(),
                idempotencyKey.trim(),
                normalizedReference
            );
        }
    }

    public record LateFeeAssessmentDto(
        MoneyDto assessedLateFee,
        MoneyDto penaltyCharge,
        boolean gracePeriodApplied,
        boolean respaTransferSafeHarborApplied,
        boolean fdcpaDisputeFreezeApplied,
        boolean charityRouted,
        String assessmentReason
    ) {
        public static LateFeeAssessmentDto from(LateFeeAssessment assessment) {
            return new LateFeeAssessmentDto(
                MoneyDto.from(assessment.assessedLateFee()),
                MoneyDto.from(assessment.penaltyCharge()),
                assessment.gracePeriodApplied(),
                assessment.respaTransferSafeHarborApplied(),
                assessment.fdcpaDisputeFreezeApplied(),
                assessment.charityRouted(),
                assessment.assessmentReason()
            );
        }
    }

    public record RegulatoryComplianceDto(
        boolean tilaCompliant,
        boolean respaCompliant,
        boolean fdcpaCompliant,
        List<String> complianceNotes
    ) {
        public static RegulatoryComplianceDto from(RegulatoryComplianceReport report) {
            return new RegulatoryComplianceDto(
                report.tilaCompliant(),
                report.respaCompliant(),
                report.fdcpaCompliant(),
                report.complianceNotes()
            );
        }
    }

    public record WaterfallAllocationResponse(
        String allocationId,
        String loanId,
        String payerId,
        MoneyDto paymentAmount,
        LateFeeAssessmentDto lateFeeAssessment,
        MoneyDto totalFeesDueBeforePayment,
        MoneyDto interestDueBeforePayment,
        MoneyDto principalDueBeforePayment,
        MoneyDto feesApplied,
        MoneyDto charityAmountRouted,
        MoneyDto interestApplied,
        MoneyDto principalApplied,
        MoneyDto unappliedExcess,
        MoneyDto remainingFeesDue,
        MoneyDto remainingInterestDue,
        MoneyDto remainingPrincipalDue,
        MoneyDto totalRemainingBalance,
        boolean partialPayment,
        PartialPaymentDisposition partialPaymentDisposition,
        RegulatoryComplianceDto compliance,
        String idempotencyKey,
        String fapiInteractionId,
        Instant processedAt
    ) {
        public static WaterfallAllocationResponse from(WaterfallAllocationResult result) {
            return new WaterfallAllocationResponse(
                result.allocationId(),
                result.loanId(),
                result.payerId(),
                MoneyDto.from(result.paymentAmount()),
                LateFeeAssessmentDto.from(result.lateFeeAssessment()),
                MoneyDto.from(result.totalFeesDueBeforePayment()),
                MoneyDto.from(result.interestDueBeforePayment()),
                MoneyDto.from(result.principalDueBeforePayment()),
                MoneyDto.from(result.feesApplied()),
                MoneyDto.from(result.charityAmountRouted()),
                MoneyDto.from(result.interestApplied()),
                MoneyDto.from(result.principalApplied()),
                MoneyDto.from(result.unappliedExcess()),
                MoneyDto.from(result.remainingFeesDue()),
                MoneyDto.from(result.remainingInterestDue()),
                MoneyDto.from(result.remainingPrincipalDue()),
                MoneyDto.from(result.totalRemainingBalance()),
                result.partialPayment(),
                result.partialPaymentDisposition(),
                RegulatoryComplianceDto.from(result.compliance()),
                result.idempotencyKey(),
                result.fapiInteractionId(),
                result.processedAt()
            );
        }
    }

    public record IdempotencyStatusResponse(
        String operation,
        String idempotencyKey,
        String requestHash,
        int outcomeStatus,
        String payloadType,
        Instant createdAt,
        Instant expiresAt
    ) {
        public static IdempotencyStatusResponse from(
            String operationSlug,
            com.masrufi.framework.application.idempotency.FinancialIdempotencyService.IdempotencyRecordSummary summary
        ) {
            return new IdempotencyStatusResponse(
                operationSlug,
                summary.idempotencyKey(),
                summary.requestHash(),
                summary.outcomeStatus(),
                summary.payloadType(),
                summary.createdAt(),
                summary.expiresAt()
            );
        }
    }
}
