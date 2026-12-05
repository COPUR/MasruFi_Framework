package com.masrufi.framework.infrastructure.persistence.waterfall;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

    private final PaymentWaterfallLedgerSpringDataRepository repository;
    private final ObjectMapper objectMapper;

    public JpaPaymentWaterfallLedgerAdapter(
        PaymentWaterfallLedgerSpringDataRepository repository,
        ObjectMapper objectMapper
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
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
            result.charityAmountRouted().getAmount(),
            result.lateFeeAssessment().gracePeriodApplied(),
            result.lateFeeAssessment().respaTransferSafeHarborApplied(),
            result.lateFeeAssessment().fdcpaDisputeFreezeApplied(),
            result.lateFeeAssessment().assessmentReason(),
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
            serializeNotes(result.compliance().complianceNotes()),
            result.paymentReceivedDate(),
            result.creditedDate(),
            result.paymentReference(),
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
            .map(this::toResult)
            .toList();
    }

    private WaterfallAllocationResult toResult(PaymentWaterfallLedgerJpaEntity e) {
        String ccy = e.getCurrency();
        Money feesApplied = new Money(e.getFeesApplied(), ccy);
        Money charityAmountRouted = new Money(e.getCharityAmountRouted(), ccy);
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
                e.isGracePeriodApplied(),
                e.isRespaTransferSafeHarborApplied(),
                e.isFdcpaDisputeFreezeApplied(),
                e.isCharityRouted(),
                e.getAssessmentReason()
            ),
            feesApplied.add(charityAmountRouted).add(remFees),
            interestApplied.add(remInterest),
            principalApplied.add(remPrincipal),
            feesApplied,
            charityAmountRouted,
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
                deserializeNotes(e.getComplianceNotes())
            ),
            e.getPaymentReceivedDate(),
            e.getCreditedDate(),
            e.getPaymentReference(),
            e.getIdempotencyKey(),
            e.getFapiInteractionId(),
            e.getProcessedAt()
        );
    }

    private String serializeNotes(List<String> notes) {
        try {
            return objectMapper.writeValueAsString(notes == null ? List.of() : notes);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize waterfall compliance notes", ex);
        }
    }

    private List<String> deserializeNotes(String json) {
        try {
            return List.copyOf(objectMapper.readValue(json, STRING_LIST));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize waterfall compliance notes", ex);
        }
    }
}
