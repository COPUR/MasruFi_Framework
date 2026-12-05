package com.masrufi.framework.infrastructure.persistence.waterfall;

import com.masrufi.framework.application.waterfall.LateFeeAssessment;
import com.masrufi.framework.application.waterfall.PartialPaymentDisposition;
import com.masrufi.framework.application.waterfall.PaymentWaterfallLedgerPort;
import com.masrufi.framework.application.waterfall.RegulatoryComplianceReport;
import com.masrufi.framework.application.waterfall.WaterfallAccountMode;
import com.masrufi.framework.application.waterfall.WaterfallAllocationResult;
import com.masrufi.framework.domain.common.Money;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * JPA persistence adapter storing waterfall allocations in {@code msf_payment_waterfall_ledger}.
 */
@Component
public class JpaPaymentWaterfallLedgerAdapter implements PaymentWaterfallLedgerPort {

    private final PaymentWaterfallLedgerSpringDataRepository repository;

    public JpaPaymentWaterfallLedgerAdapter(PaymentWaterfallLedgerSpringDataRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    public WaterfallAllocationResult save(WaterfallAllocationResult result, WaterfallAccountMode accountMode) {
        PaymentWaterfallLedgerJpaEntity entity = new PaymentWaterfallLedgerJpaEntity(
            result.allocationId(),
            result.loanId(),
            result.payerId(),
            accountMode.name(),
            result.paymentAmount().getAmount(),
            result.paymentAmount().getCurrency(),
            result.lateFeeAssessment().assessedLateFee().getAmount(),
            result.lateFeeAssessment().penaltyCharge().getAmount(),
            result.feesApplied().getAmount(),
            result.interestApplied().getAmount(),
            result.principalApplied().getAmount(),
            result.unappliedExcess().getAmount(),
            result.remainingFeesDue().getAmount(),
            result.remainingInterestDue().getAmount(),
            result.remainingPrincipalDue().getAmount(),
            result.totalRemainingBalance().getAmount(),
            result.partialPayment(),
            result.partialPaymentDisposition().name(),
            result.lateFeeAssessment().charityRouted(),
            result.compliance().tilaCompliant(),
            result.compliance().respaCompliant(),
            result.compliance().fdcpaCompliant(),
            result.idempotencyKey(),
            result.fapiInteractionId(),
            result.processedAt(),
            true
        );
        repository.saveAndFlush(entity);
        return result;
    }

    @Override
    public List<WaterfallAllocationResult> findByLoanId(String loanId) {
        return repository.findByLoanIdOrderByProcessedAtAsc(loanId).stream()
            .map(JpaPaymentWaterfallLedgerAdapter::toResult)
            .toList();
    }

    private static WaterfallAllocationResult toResult(PaymentWaterfallLedgerJpaEntity e) {
        String ccy = e.getCurrency();
        Money feesApplied = new Money(e.getFeesApplied(), ccy);
        Money interestApplied = new Money(e.getInterestApplied(), ccy);
        Money principalApplied = new Money(e.getPrincipalApplied(), ccy);
        Money remFees = new Money(e.getRemainingFeesDue(), ccy);
        Money remInterest = new Money(e.getRemainingInterestDue(), ccy);
        Money remPrincipal = new Money(e.getRemainingPrincipalDue(), ccy);

        return new WaterfallAllocationResult(
            e.getAllocationId(),
            e.getLoanId(),
            e.getPayerId(),
            new Money(e.getPaymentAmount(), ccy),
            new LateFeeAssessment(
                new Money(e.getAssessedLateFee(), ccy),
                new Money(e.getPenaltyCharge(), ccy),
                false,
                false,
                false,
                e.isCharityRouted(),
                "Persisted ledger record"
            ),
            feesApplied.add(remFees),
            interestApplied.add(remInterest),
            principalApplied.add(remPrincipal),
            feesApplied,
            interestApplied,
            principalApplied,
            new Money(e.getUnappliedExcess(), ccy),
            remFees,
            remInterest,
            remPrincipal,
            new Money(e.getTotalRemainingBalance(), ccy),
            e.isPartialPayment(),
            PartialPaymentDisposition.valueOf(e.getPartialPaymentDisposition()),
            new RegulatoryComplianceReport(
                e.isTilaCompliant(),
                e.isRespaCompliant(),
                e.isFdcpaCompliant(),
                List.of()
            ),
            e.getIdempotencyKey(),
            e.getFapiInteractionId(),
            e.getProcessedAt()
        );
    }
}
