package com.masrufi.framework.application.waterfall;

import com.masrufi.framework.application.service.PaymentValidationException;
import com.masrufi.framework.domain.common.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Banking payment allocation waterfall service (SEC-T38 / MSF-9) enforcing strict
 * fees -> interest -> principal allocation, late-fee & penalty assessment, partial-payment
 * tracking, Sharia zero-riba safeguards, and TILA / RESPA / FDCPA compliance checks.
 */
@Service
public class PaymentAllocationWaterfallService {

    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentAllocationWaterfallService.class);
    private static final BigDecimal DAYS_IN_YEAR = new BigDecimal("365");

    private final PaymentWaterfallProperties properties;
    private final PaymentWaterfallLedgerPort ledgerPort;
    private final Clock clock;

    @Autowired
    public PaymentAllocationWaterfallService(
        PaymentWaterfallProperties properties,
        ObjectProvider<PaymentWaterfallLedgerPort> ledgerPortProvider,
        ObjectProvider<Clock> clockProvider
    ) {
        this(
            properties,
            ledgerPortProvider != null ? ledgerPortProvider.getIfAvailable() : null,
            clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC()
        );
    }

    public PaymentAllocationWaterfallService(PaymentWaterfallProperties properties, Clock clock) {
        this(properties, null, clock);
    }

    public PaymentAllocationWaterfallService(
        PaymentWaterfallProperties properties,
        PaymentWaterfallLedgerPort ledgerPort,
        Clock clock
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.ledgerPort = ledgerPort;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public WaterfallAllocationResult allocatePayment(PaymentWaterfallCommand command) {
        validateCommand(command);

        String currency = command.paymentAmount().getCurrency();
        LateFeeAssessment lateFeeAssessment = assessLateFeeAndPenalty(command, currency);
        validateFeeAuthorization(command, lateFeeAssessment);

        Money servicerFeesDue = lateFeeAssessment.charityRouted()
            ? command.existingFeesDue()
            : command.existingFeesDue()
                .add(lateFeeAssessment.assessedLateFee())
                .add(lateFeeAssessment.penaltyCharge());
        Money charityDue = lateFeeAssessment.charityRouted()
            ? lateFeeAssessment.assessedLateFee()
            : Money.ofZero(currency);
        Money totalFeesDue = servicerFeesDue.add(charityDue);
        Money interestDue = command.accruedInterestDue();
        Money principalDue = command.principalDue();

        BigDecimal remainingPayment = command.paymentAmount().getAmount();

        BigDecimal feesAppliedAmt = remainingPayment.min(servicerFeesDue.getAmount());
        remainingPayment = remainingPayment.subtract(feesAppliedAmt);

        BigDecimal charityRoutedAmt = remainingPayment.min(charityDue.getAmount());
        remainingPayment = remainingPayment.subtract(charityRoutedAmt);

        BigDecimal interestAppliedAmt = remainingPayment.min(interestDue.getAmount());
        remainingPayment = remainingPayment.subtract(interestAppliedAmt);

        BigDecimal principalAppliedAmt = remainingPayment.min(principalDue.getAmount());
        remainingPayment = remainingPayment.subtract(principalAppliedAmt);

        Money feesApplied = new Money(feesAppliedAmt, currency);
        Money charityAmountRouted = new Money(charityRoutedAmt, currency);
        Money interestApplied = new Money(interestAppliedAmt, currency);
        Money principalApplied = new Money(principalAppliedAmt, currency);
        Money unappliedExcess = new Money(remainingPayment, currency);

        Money remainingFees = totalFeesDue.subtract(feesApplied).subtract(charityAmountRouted);
        Money remainingInterest = interestDue.subtract(interestApplied);
        Money remainingPrincipal = principalDue.subtract(principalApplied);
        Money totalRemaining = remainingFees.add(remainingInterest).add(remainingPrincipal);

        boolean partialPayment = totalRemaining.getAmount().compareTo(BigDecimal.ZERO) > 0;
        PartialPaymentDisposition disposition;
        if (unappliedExcess.getAmount().compareTo(BigDecimal.ZERO) > 0) {
            disposition = PartialPaymentDisposition.OVERPAYMENT_WITH_EXCESS;
        } else if (partialPayment) {
            disposition = PartialPaymentDisposition.PARTIAL_APPLIED_WATERFALL;
        } else {
            disposition = PartialPaymentDisposition.FULL_PAYMENT;
        }

        RegulatoryComplianceReport compliance = evaluateCompliance(command, lateFeeAssessment);
        String normalizedReference = command.paymentReference() == null || command.paymentReference().isBlank()
            ? null
            : command.paymentReference().trim();

        WaterfallAllocationResult result = new WaterfallAllocationResult(
            UUID.randomUUID().toString(),
            command.loanId().trim(),
            command.payerId().trim(),
            command.paymentAmount(),
            lateFeeAssessment,
            totalFeesDue,
            interestDue,
            principalDue,
            feesApplied,
            charityAmountRouted,
            interestApplied,
            principalApplied,
            unappliedExcess,
            remainingFees,
            remainingInterest,
            remainingPrincipal,
            totalRemaining,
            partialPayment,
            disposition,
            compliance,
            command.paymentReceivedDate(),
            command.creditedDate(),
            normalizedReference,
            command.idempotencyKey().trim(),
            command.fapiInteractionId().trim(),
            Instant.now(clock)
        );

        if (ledgerPort != null) {
            result = ledgerPort.save(result, command.accountMode());
        }

        LOGGER.info(
            "Waterfall payment allocated allocationId={} loanId={} feesApplied={} charityAmountRouted={} interestApplied={} principalApplied={} partial={} fapiInteractionId={}",
            result.allocationId(),
            result.loanId(),
            feesApplied,
            charityAmountRouted,
            interestApplied,
            principalApplied,
            partialPayment,
            result.fapiInteractionId()
        );
        return result;
    }

    private LateFeeAssessment assessLateFeeAndPenalty(PaymentWaterfallCommand command, String currency) {
        boolean charityRouted = command.accountMode() == WaterfallAccountMode.SHARIA_ZERO_RIBA;

        if (command.daysPastDue() <= 0 || command.overdueInstallmentAmount().getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            return new LateFeeAssessment(
                Money.ofZero(currency),
                Money.ofZero(currency),
                false,
                false,
                false,
                charityRouted,
                "Current account; no delinquency charge assessed"
            );
        }

        if (command.daysPastDue() <= properties.getGracePeriodDays()) {
            return new LateFeeAssessment(
                Money.ofZero(currency),
                Money.ofZero(currency),
                true,
                false,
                false,
                charityRouted,
                "Within contractual/RESPA grace period (" + properties.getGracePeriodDays() + " days)"
            );
        }

        if (command.servicingTransferDaysElapsed() != null
            && command.servicingTransferDaysElapsed() <= properties.getRespaTransferProtectionDays()) {
            return new LateFeeAssessment(
                Money.ofZero(currency),
                Money.ofZero(currency),
                false,
                true,
                false,
                charityRouted,
                "RESPA 12 CFR 1024.33 60-day servicing transfer safe harbor applied"
            );
        }

        if (command.activeValidationDispute()) {
            return new LateFeeAssessment(
                Money.ofZero(currency),
                Money.ofZero(currency),
                false,
                false,
                true,
                charityRouted,
                "FDCPA 15 U.S.C. 1692g(b) validation dispute freeze applied"
            );
        }

        // Anti-pyramiding (FDCPA / Reg Z): late fee calculated strictly on overdue installment, never on prior fees.
        BigDecimal rawLateFee = command.overdueInstallmentAmount().getAmount()
            .multiply(properties.getLateFeeRate())
            .setScale(2, RoundingMode.HALF_UP);
        BigDecimal cappedLateFee = rawLateFee.min(properties.getMaxLateFee());
        Money assessedLateFee = new Money(cappedLateFee, currency);

        Money penaltyCharge = Money.ofZero(currency);
        if (!charityRouted && command.contractPenaltyApr() != null && command.contractPenaltyApr().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal effectiveApr = command.contractPenaltyApr().min(properties.getMaxPenaltyApr());
            BigDecimal rawPenalty = command.overdueInstallmentAmount().getAmount()
                .multiply(effectiveApr)
                .multiply(BigDecimal.valueOf(command.daysPastDue()))
                .divide(DAYS_IN_YEAR, 2, RoundingMode.HALF_UP);
            penaltyCharge = new Money(rawPenalty, currency);
        }

        String reason = charityRouted
            ? "Late commitment fee assessed and routed to charity fund (zero riba penalty)"
            : "Late fee and prorated penalty assessed past grace period";
        return new LateFeeAssessment(
            assessedLateFee,
            penaltyCharge,
            false,
            false,
            false,
            charityRouted,
            reason
        );
    }

    private RegulatoryComplianceReport evaluateCompliance(
        PaymentWaterfallCommand command,
        LateFeeAssessment lateFeeAssessment
    ) {
        List<String> notes = new ArrayList<>();

        boolean promptCrediting = !command.creditedDate().isAfter(command.paymentReceivedDate());
        boolean tilaCompliant = promptCrediting;
        notes.add(promptCrediting
            ? "TILA 12 CFR 1026.36: prompt crediting satisfied on received date " + command.paymentReceivedDate()
            : "TILA 12 CFR 1026.36 violation risk: creditedDate " + command.creditedDate()
                + " is after paymentReceivedDate " + command.paymentReceivedDate());

        boolean withinLateFeeCap = lateFeeAssessment.assessedLateFee().getAmount().compareTo(properties.getMaxLateFee()) <= 0;
        boolean transferSafeHarborHonored = command.servicingTransferDaysElapsed() == null
            || command.servicingTransferDaysElapsed() > properties.getRespaTransferProtectionDays()
            || lateFeeAssessment.respaTransferSafeHarborApplied();
        boolean respaCompliant = withinLateFeeCap && transferSafeHarborHonored;
        notes.add("RESPA 12 CFR 1024.33/35: grace=" + properties.getGracePeriodDays()
            + "d, cap=" + properties.getMaxLateFee()
            + ", transferSafeHarbor=" + lateFeeAssessment.respaTransferSafeHarborApplied());

        boolean disputeHoldHonored = !command.activeValidationDispute() || lateFeeAssessment.fdcpaDisputeFreezeApplied();
        boolean noUnauthorizedFees = command.feeAuthorizedByAgreement()
            || (command.existingFeesDue().getAmount().compareTo(BigDecimal.ZERO) == 0
                && lateFeeAssessment.assessedLateFee().getAmount().compareTo(BigDecimal.ZERO) == 0
                && lateFeeAssessment.penaltyCharge().getAmount().compareTo(BigDecimal.ZERO) == 0);
        boolean fdcpaCompliant = noUnauthorizedFees && disputeHoldHonored;
        notes.add("FDCPA 15 U.S.C. 1692f/g: feeAuthorized=" + command.feeAuthorizedByAgreement()
            + ", disputeFreeze=" + lateFeeAssessment.fdcpaDisputeFreezeApplied()
            + ", antiFeePyramiding=true");
        if (lateFeeAssessment.charityRouted()) {
            notes.add("AAOIFI Standard No. 3: Gharamah charity commitment segregated from servicer fees");
        }

        return new RegulatoryComplianceReport(tilaCompliant, respaCompliant, fdcpaCompliant, List.copyOf(notes));
    }

    private static void validateFeeAuthorization(PaymentWaterfallCommand command, LateFeeAssessment assessment) {
        if (!command.feeAuthorizedByAgreement()
            && (assessment.assessedLateFee().getAmount().compareTo(BigDecimal.ZERO) > 0
                || assessment.penaltyCharge().getAmount().compareTo(BigDecimal.ZERO) > 0)) {
            throw new PaymentValidationException(
                "FDCPA 15 U.S.C. 1692f(1): fees cannot be collected or assessed unless expressly authorized by agreement."
            );
        }
    }

    private static void validateCommand(PaymentWaterfallCommand command) {
        if (command == null) {
            throw new PaymentValidationException("PaymentWaterfallCommand must not be null.");
        }
        requireNonBlank(command.loanId(), "loanId");
        requireNonBlank(command.payerId(), "payerId");
        requireNonBlank(command.idempotencyKey(), "X-Idempotency-Key");
        requireNonBlank(command.fapiInteractionId(), "X-FAPI-Interaction-ID");
        if (command.accountMode() == null) {
            throw new PaymentValidationException("accountMode must not be null.");
        }
        if (command.paymentAmount() == null || command.paymentAmount().getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new PaymentValidationException("paymentAmount must be strictly positive.");
        }

        String currency = command.paymentAmount().getCurrency();
        requireNonNegativeSameCurrency(command.existingFeesDue(), currency, "existingFeesDue");
        requireNonNegativeSameCurrency(command.accruedInterestDue(), currency, "accruedInterestDue");
        requireNonNegativeSameCurrency(command.principalDue(), currency, "principalDue");
        requireNonNegativeSameCurrency(command.overdueInstallmentAmount(), currency, "overdueInstallmentAmount");

        if (command.daysPastDue() < 0) {
            throw new PaymentValidationException("daysPastDue must not be negative.");
        }
        if (command.servicingTransferDaysElapsed() != null && command.servicingTransferDaysElapsed() < 0) {
            throw new PaymentValidationException("servicingTransferDaysElapsed must not be negative.");
        }
        if (command.paymentReceivedDate() == null || command.creditedDate() == null) {
            throw new PaymentValidationException("paymentReceivedDate and creditedDate must not be null.");
        }
        if (command.creditedDate().isAfter(command.paymentReceivedDate())) {
            throw new PaymentValidationException(
                "TILA 12 CFR 1026.36(c)(1)(i): creditedDate (" + command.creditedDate()
                    + ") must not be after paymentReceivedDate (" + command.paymentReceivedDate() + ")."
            );
        }
        if (command.contractPenaltyApr() != null && command.contractPenaltyApr().compareTo(BigDecimal.ZERO) < 0) {
            throw new PaymentValidationException("contractPenaltyApr must not be negative.");
        }
        if (!command.feeAuthorizedByAgreement()
            && command.existingFeesDue().getAmount().compareTo(BigDecimal.ZERO) > 0) {
            throw new PaymentValidationException(
                "FDCPA 15 U.S.C. 1692f(1): fees cannot be collected or assessed unless expressly authorized by agreement."
            );
        }
        if (command.accountMode() == WaterfallAccountMode.SHARIA_ZERO_RIBA) {
            if (command.accruedInterestDue().getAmount().compareTo(BigDecimal.ZERO) > 0) {
                throw new PaymentValidationException(
                    "Sharia zero-riba compliance: accruedInterestDue must be zero for SHARIA_ZERO_RIBA accounts."
                );
            }
            if (command.contractPenaltyApr() != null && command.contractPenaltyApr().compareTo(BigDecimal.ZERO) > 0) {
                throw new PaymentValidationException(
                    "Sharia zero-riba compliance: contractual penalty APR is prohibited for SHARIA_ZERO_RIBA accounts."
                );
            }
        }
    }

    private static void requireNonNegativeSameCurrency(Money money, String expectedCurrency, String fieldName) {
        if (money == null) {
            throw new PaymentValidationException(fieldName + " must not be null.");
        }
        if (!expectedCurrency.equals(money.getCurrency())) {
            throw new PaymentValidationException(
                fieldName + " currency " + money.getCurrency() + " must match payment currency " + expectedCurrency + "."
            );
        }
        if (money.getAmount().compareTo(BigDecimal.ZERO) < 0) {
            throw new PaymentValidationException(fieldName + " must not be negative.");
        }
    }

    private static void requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new PaymentValidationException(fieldName + " must not be blank.");
        }
    }
}
