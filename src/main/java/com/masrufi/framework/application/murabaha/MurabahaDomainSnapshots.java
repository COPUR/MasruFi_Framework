package com.masrufi.framework.application.murabaha;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.service.PaymentAllocation;
import com.masrufi.framework.application.service.PaymentReceipt;
import com.masrufi.framework.application.waterfall.LateFeeAssessment;
import com.masrufi.framework.application.waterfall.PartialPaymentDisposition;
import com.masrufi.framework.application.waterfall.RegulatoryComplianceReport;
import com.masrufi.framework.application.waterfall.WaterfallAllocationResult;
import com.masrufi.framework.domain.common.Money;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaInstallment;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Jackson snapshot mapper keeping pure domain aggregates free of serialization annotations.
 */
public final class MurabahaDomainSnapshots {

    private MurabahaDomainSnapshots() {}

    public record MandateSnapshot(
        String mandateId,
        String agentId,
        String customerId,
        Set<String> scopes,
        long maxFinancingMinor,
        long dailyAggregateCapMinor,
        long consumedDailyMinor,
        LocalDate lastUsageDate,
        String currency,
        Set<String> allowedAssetCategories,
        Instant expiresAt,
        boolean revoked,
        long version
    ) {
        public static MandateSnapshot from(AgentMandate m) {
            return new MandateSnapshot(
                m.getMandateId(),
                m.getAgentId(),
                m.getCustomerId(),
                m.getScopes(),
                m.getMaxFinancingMinor(),
                m.getDailyAggregateCapMinor(),
                m.getConsumedDailyMinor(),
                m.getLastUsageDate(),
                m.getCurrency(),
                m.getAllowedAssetCategories(),
                m.getExpiresAt(),
                m.isRevoked(),
                m.getVersion()
            );
        }

        public AgentMandate toDomain() {
            return AgentMandate.rehydrate(
                mandateId,
                agentId,
                customerId,
                scopes,
                maxFinancingMinor,
                dailyAggregateCapMinor,
                consumedDailyMinor,
                lastUsageDate,
                currency,
                allowedAssetCategories,
                expiresAt,
                revoked,
                version
            );
        }
    }

    public record CaseSnapshot(
        String caseId,
        String mandateId,
        String customerId,
        String assetCategory,
        String assetDescription,
        String supplierRef,
        long costPriceMinor,
        long markupMinor,
        String currency,
        int installmentCount,
        String shariaRuleVersion,
        MurabahaCaseStatus status,
        List<String> screeningNotes,
        String assetAcquisitionRef,
        String humanSignerId,
        String signatureReference,
        Instant signedAt,
        boolean humanSignatureRecorded,
        List<MurabahaInstallment> installments,
        Instant markupAmendedAt,
        int markupAmendmentCount,
        boolean financierAssetOwned,
        Instant assetOwnershipRecordedAt,
        String assetOwnershipEvidenceRef,
        long version
    ) {
        public static CaseSnapshot from(MurabahaFinancingCase c) {
            return new CaseSnapshot(
                c.getCaseId(),
                c.getMandateId(),
                c.getCustomerId(),
                c.getAssetCategory(),
                c.getAssetDescription(),
                c.getSupplierRef(),
                c.getCostPriceMinor(),
                c.getMarkupMinor(),
                c.getCurrency(),
                c.getInstallmentCount(),
                c.getShariaRuleVersion(),
                c.getStatus(),
                c.getScreeningNotes(),
                c.getAssetAcquisitionRef(),
                c.getHumanSignerId(),
                c.getSignatureReference(),
                c.getSignedAt(),
                c.isHumanSignatureRecorded(),
                c.getInstallments(),
                c.getMarkupAmendedAt(),
                c.getMarkupAmendmentCount(),
                c.isFinancierAssetOwned(),
                c.getAssetOwnershipRecordedAt(),
                c.getAssetOwnershipEvidenceRef(),
                c.getVersion()
            );
        }

        public MurabahaFinancingCase toDomain() {
            return MurabahaFinancingCase.rehydrate(
                caseId,
                mandateId,
                customerId,
                assetCategory,
                assetDescription,
                supplierRef,
                costPriceMinor,
                markupMinor,
                currency,
                installmentCount,
                shariaRuleVersion,
                status,
                screeningNotes,
                assetAcquisitionRef,
                humanSignerId,
                signatureReference,
                signedAt,
                humanSignatureRecorded,
                installments,
                null,
                null,
                0L,
                false,
                markupAmendedAt,
                markupAmendmentCount,
                financierAssetOwned,
                assetOwnershipRecordedAt,
                assetOwnershipEvidenceRef,
                version
            );
        }
    }

    public record MoneySnapshot(BigDecimal amount, String currency) {
        public static MoneySnapshot from(Money money) {
            return new MoneySnapshot(money.getAmount(), money.getCurrency());
        }

        public Money toDomain() {
            return new Money(amount, currency);
        }
    }

    public record LateFeeSnapshot(
        MoneySnapshot assessedLateFee,
        MoneySnapshot penaltyCharge,
        boolean gracePeriodApplied,
        boolean respaTransferSafeHarborApplied,
        boolean fdcpaDisputeFreezeApplied,
        boolean charityRouted,
        String assessmentReason
    ) {
        public static LateFeeSnapshot from(LateFeeAssessment a) {
            return new LateFeeSnapshot(
                MoneySnapshot.from(a.assessedLateFee()),
                MoneySnapshot.from(a.penaltyCharge()),
                a.gracePeriodApplied(),
                a.respaTransferSafeHarborApplied(),
                a.fdcpaDisputeFreezeApplied(),
                a.charityRouted(),
                a.assessmentReason()
            );
        }

        public LateFeeAssessment toDomain() {
            return new LateFeeAssessment(
                assessedLateFee.toDomain(),
                penaltyCharge.toDomain(),
                gracePeriodApplied,
                respaTransferSafeHarborApplied,
                fdcpaDisputeFreezeApplied,
                charityRouted,
                assessmentReason
            );
        }
    }

    public record WaterfallAllocationSnapshot(
        String allocationId,
        String loanId,
        String payerId,
        MoneySnapshot paymentAmount,
        LateFeeSnapshot lateFeeAssessment,
        MoneySnapshot totalFeesDueBeforePayment,
        MoneySnapshot interestDueBeforePayment,
        MoneySnapshot principalDueBeforePayment,
        MoneySnapshot feesApplied,
        MoneySnapshot charityAmountRouted,
        MoneySnapshot interestApplied,
        MoneySnapshot principalApplied,
        MoneySnapshot unappliedExcess,
        MoneySnapshot remainingFeesDue,
        MoneySnapshot remainingInterestDue,
        MoneySnapshot remainingPrincipalDue,
        MoneySnapshot totalRemainingBalance,
        boolean partialPayment,
        PartialPaymentDisposition partialPaymentDisposition,
        RegulatoryComplianceReport compliance,
        LocalDate paymentReceivedDate,
        LocalDate creditedDate,
        String paymentReference,
        String idempotencyKey,
        String fapiInteractionId,
        Instant processedAt
    ) {
        public static WaterfallAllocationSnapshot from(WaterfallAllocationResult r) {
            return new WaterfallAllocationSnapshot(
                r.allocationId(),
                r.loanId(),
                r.payerId(),
                MoneySnapshot.from(r.paymentAmount()),
                LateFeeSnapshot.from(r.lateFeeAssessment()),
                MoneySnapshot.from(r.totalFeesDueBeforePayment()),
                MoneySnapshot.from(r.interestDueBeforePayment()),
                MoneySnapshot.from(r.principalDueBeforePayment()),
                MoneySnapshot.from(r.feesApplied()),
                MoneySnapshot.from(r.charityAmountRouted()),
                MoneySnapshot.from(r.interestApplied()),
                MoneySnapshot.from(r.principalApplied()),
                MoneySnapshot.from(r.unappliedExcess()),
                MoneySnapshot.from(r.remainingFeesDue()),
                MoneySnapshot.from(r.remainingInterestDue()),
                MoneySnapshot.from(r.remainingPrincipalDue()),
                MoneySnapshot.from(r.totalRemainingBalance()),
                r.partialPayment(),
                r.partialPaymentDisposition(),
                r.compliance(),
                r.paymentReceivedDate(),
                r.creditedDate(),
                r.paymentReference(),
                r.idempotencyKey(),
                r.fapiInteractionId(),
                r.processedAt()
            );
        }

        public WaterfallAllocationResult toDomain() {
            return new WaterfallAllocationResult(
                allocationId,
                loanId,
                payerId,
                paymentAmount.toDomain(),
                lateFeeAssessment.toDomain(),
                totalFeesDueBeforePayment.toDomain(),
                interestDueBeforePayment.toDomain(),
                principalDueBeforePayment.toDomain(),
                feesApplied.toDomain(),
                charityAmountRouted.toDomain(),
                interestApplied.toDomain(),
                principalApplied.toDomain(),
                unappliedExcess.toDomain(),
                remainingFeesDue.toDomain(),
                remainingInterestDue.toDomain(),
                remainingPrincipalDue.toDomain(),
                totalRemainingBalance.toDomain(),
                partialPayment,
                partialPaymentDisposition,
                compliance,
                paymentReceivedDate,
                creditedDate,
                paymentReference,
                idempotencyKey,
                fapiInteractionId,
                processedAt
            );
        }
    }

    public record PaymentAllocationSnapshot(
        MoneySnapshot principalApplied,
        MoneySnapshot voluntaryHiba,
        MoneySnapshot remainingBalanceAfterPayment
    ) {
        public static PaymentAllocationSnapshot from(PaymentAllocation a) {
            return new PaymentAllocationSnapshot(
                MoneySnapshot.from(a.principalApplied()),
                MoneySnapshot.from(a.voluntaryHiba()),
                MoneySnapshot.from(a.remainingBalanceAfterPayment())
            );
        }

        public PaymentAllocation toDomain() {
            return new PaymentAllocation(
                principalApplied.toDomain(),
                voluntaryHiba.toDomain(),
                remainingBalanceAfterPayment.toDomain()
            );
        }
    }

    public record PaymentReceiptSnapshot(
        String paymentId,
        String loanId,
        String payerId,
        MoneySnapshot amount,
        PaymentAllocationSnapshot allocation,
        String idempotencyKey,
        String fapiInteractionId,
        String paymentReference,
        PaymentReceipt.PaymentStatus status,
        Instant processedAt
    ) {
        public static PaymentReceiptSnapshot from(PaymentReceipt r) {
            return new PaymentReceiptSnapshot(
                r.paymentId(),
                r.loanId(),
                r.payerId(),
                MoneySnapshot.from(r.amount()),
                PaymentAllocationSnapshot.from(r.allocation()),
                r.idempotencyKey(),
                r.fapiInteractionId(),
                r.paymentReference(),
                r.status(),
                r.processedAt()
            );
        }

        public PaymentReceipt toDomain() {
            return new PaymentReceipt(
                paymentId,
                loanId,
                payerId,
                amount.toDomain(),
                allocation.toDomain(),
                idempotencyKey,
                fapiInteractionId,
                paymentReference,
                status,
                processedAt
            );
        }
    }

    public record KillSwitchSnapshot(
        String agentId,
        boolean engaged,
        String reason,
        String engagedBy,
        Instant engagedAt,
        String releasedBy,
        Instant releasedAt,
        long version
    ) {
        public static KillSwitchSnapshot from(AgentKillSwitch ks) {
            return new KillSwitchSnapshot(
                ks.getAgentId(),
                ks.isEngaged(),
                ks.getReason(),
                ks.getEngagedBy(),
                ks.getEngagedAt(),
                ks.getReleasedBy(),
                ks.getReleasedAt(),
                ks.getVersion()
            );
        }

        public AgentKillSwitch toDomain() {
            return AgentKillSwitch.rehydrate(
                agentId,
                engaged,
                reason,
                engagedBy,
                engagedAt,
                releasedBy,
                releasedAt,
                version
            );
        }
    }

    public static String serializeDomainObject(Object value, ObjectMapper mapper) {
        try {
            if (value instanceof AgentKillSwitch killSwitch) {
                return mapper.writeValueAsString(KillSwitchSnapshot.from(killSwitch));
            }
            if (value instanceof AgentMandate mandate) {
                return mapper.writeValueAsString(MandateSnapshot.from(mandate));
            }
            if (value instanceof MurabahaFinancingCase financingCase) {
                return mapper.writeValueAsString(CaseSnapshot.from(financingCase));
            }
            if (value instanceof WaterfallAllocationResult allocationResult) {
                return mapper.writeValueAsString(WaterfallAllocationSnapshot.from(allocationResult));
            }
            if (value instanceof PaymentReceipt receipt) {
                return mapper.writeValueAsString(PaymentReceiptSnapshot.from(receipt));
            }
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize idempotency response", ex);
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> T deserializeDomainObject(String json, Class<T> targetType, ObjectMapper mapper) {
        try {
            if (AgentKillSwitch.class.equals(targetType)) {
                return (T) mapper.readValue(json, KillSwitchSnapshot.class).toDomain();
            }
            if (AgentMandate.class.equals(targetType)) {
                return (T) mapper.readValue(json, MandateSnapshot.class).toDomain();
            }
            if (MurabahaFinancingCase.class.equals(targetType)) {
                return (T) mapper.readValue(json, CaseSnapshot.class).toDomain();
            }
            if (WaterfallAllocationResult.class.equals(targetType)) {
                return (T) mapper.readValue(json, WaterfallAllocationSnapshot.class).toDomain();
            }
            if (PaymentReceipt.class.equals(targetType)) {
                return (T) mapper.readValue(json, PaymentReceiptSnapshot.class).toDomain();
            }
            return mapper.readValue(json, targetType);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize idempotency response", ex);
        }
    }
}
