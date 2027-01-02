package com.masrufi.framework.api.murabaha;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaInstallment;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Strictly typed DTO records for the MSF-J1 Murabaha API (zero Map&lt;String, Object&gt;).
 */
public final class MurabahaJourneyDtos {

    private static final String ID_REGEX = "^[a-zA-Z0-9._:-]{1,64}$";
    private static final String CURRENCY_REGEX = "^[A-Z]{3}$";

    private MurabahaJourneyDtos() {}

    public record CreateMandateRequest(
        @NotBlank @Pattern(regexp = ID_REGEX) String agentId,
        @NotBlank @Pattern(regexp = ID_REGEX) String customerId,
        @NotEmpty Set<@NotBlank String> scopes,
        @NotNull @Min(1L) Long maxFinancingMinor,
        @NotNull @Min(1L) Long dailyAggregateCapMinor,
        @NotBlank @Pattern(regexp = CURRENCY_REGEX) String currency,
        @NotEmpty Set<@NotBlank String> allowedAssetCategories,
        @NotNull Instant expiresAt
    ) {}

    public record RevokeMandateRequest(
        @NotBlank String reason
    ) {}

    public record MandateResponse(
        String mandateId,
        String agentId,
        String customerId,
        Set<String> scopes,
        long maxFinancingMinor,
        long dailyAggregateCapMinor,
        long consumedDailyMinor,
        String currency,
        Set<String> allowedAssetCategories,
        Instant expiresAt,
        boolean revoked
    ) {
        public static MandateResponse from(AgentMandate mandate) {
            return new MandateResponse(
                mandate.getMandateId(),
                mandate.getAgentId(),
                mandate.getCustomerId(),
                mandate.getScopes(),
                mandate.getMaxFinancingMinor(),
                mandate.getDailyAggregateCapMinor(),
                mandate.getConsumedDailyMinor(),
                mandate.getCurrency(),
                mandate.getAllowedAssetCategories(),
                mandate.getExpiresAt(),
                mandate.isRevoked()
            );
        }
    }

    public record CreateMurabahaFinancingRequest(
        @NotBlank @Pattern(regexp = ID_REGEX) String mandateId,
        @NotBlank @Pattern(regexp = ID_REGEX) String customerId,
        @NotBlank String assetCategory,
        @NotBlank String assetDescription,
        @NotBlank @Pattern(regexp = ID_REGEX) String supplierRef,
        @NotNull @Min(1L) Long costPriceMinor,
        @NotNull @Min(0L) Long proposedMarkupMinor,
        @NotBlank @Pattern(regexp = CURRENCY_REGEX) String currency,
        @NotNull @Min(1) @Max(120) Integer installmentCount,
        @NotBlank String shariaRuleVersion
    ) {}

    public record ScreenMurabahaRequest(
        @NotBlank @Pattern(regexp = ID_REGEX) String mandateId,
        @NotNull Boolean supplierOwnershipVerified,
        @NotNull Boolean fixedNonCompoundingPrice
    ) {}

    public record RecordAssetOwnershipRequest(
        @NotBlank @Pattern(regexp = ID_REGEX) String mandateId,
        @NotNull Boolean financierOwned,
        @Pattern(regexp = ID_REGEX) String assetAcquisitionRef,
        @Pattern(regexp = ID_REGEX) String ownershipEvidenceRef
    ) {}

    public record PrepareMurabahaContractRequest(
        @NotBlank @Pattern(regexp = ID_REGEX) String mandateId,
        @Pattern(regexp = ID_REGEX) String assetAcquisitionRef
    ) {}

    public record AmendMarkupRequest(
        @NotBlank @Pattern(regexp = ID_REGEX) String mandateId,
        @NotNull @Min(0L) Long newMarkupMinor
    ) {}

    public record HumanSignatureRequest(
        @NotBlank @Pattern(regexp = ID_REGEX) String humanSignerId,
        @NotBlank @Pattern(regexp = ID_REGEX) String signatureReference,
        @NotNull Boolean approved
    ) {}

    public record GenerateScheduleRequest(
        @NotBlank @Pattern(regexp = ID_REGEX) String mandateId,
        @NotNull LocalDate firstDueDate
    ) {}

    public record PayInstallmentRequest(
        @Min(0) Integer daysLate
    ) {}

    public record EarlySettlementRequest(
        String ruleVersion
    ) {}

    public record InstallmentItem(
        int installmentNumber,
        LocalDate dueDate,
        long amountMinor,
        String currency,
        String status,
        long charityDonationMinor,
        Instant paidAt
    ) {
        public static InstallmentItem from(MurabahaInstallment inst) {
            return new InstallmentItem(
                inst.installmentNumber(),
                inst.dueDate(),
                inst.amountMinor(),
                inst.currency(),
                inst.status(),
                inst.charityDonationMinor(),
                inst.paidAt()
            );
        }
    }

    public record InstallmentPaymentResponse(
        String caseId,
        String paymentId,
        int installmentNumber,
        MurabahaCaseStatus status,
        long amountDueMinor,
        long amountPaidMinor,
        int daysLate,
        long lateChargeMinor,
        long charityDonationMinor,
        long servicerIncomeMinor,
        long interestAccruedMinor,
        long outstandingBalanceMinor,
        String currency,
        Instant paidAt
    ) {
        public static InstallmentPaymentResponse from(
            com.masrufi.framework.application.murabaha.MurabahaJourneyService.InstallmentPaymentResult r
        ) {
            return new InstallmentPaymentResponse(
                r.caseId(),
                r.paymentId(),
                r.installmentNumber(),
                r.status(),
                r.amountDueMinor(),
                r.amountPaidMinor(),
                r.daysLate(),
                r.lateChargeMinor(),
                r.charityDonationMinor(),
                r.servicerIncomeMinor(),
                r.interestAccruedMinor(),
                r.outstandingBalanceMinor(),
                r.currency(),
                r.paidAt()
            );
        }
    }

    public record EarlySettlementResponse(
        String caseId,
        MurabahaCaseStatus status,
        long settlementAmountMinor,
        long earlySettlementPenaltyMinor,
        long outstandingBalanceMinor,
        String currency,
        Instant settledAt
    ) {
        public static EarlySettlementResponse from(
            com.masrufi.framework.application.murabaha.MurabahaJourneyService.EarlySettlementResult r
        ) {
            return new EarlySettlementResponse(
                r.caseId(),
                r.status(),
                r.settlementAmountMinor(),
                r.earlySettlementPenaltyMinor(),
                r.outstandingBalanceMinor(),
                r.currency(),
                r.settledAt()
            );
        }
    }

    public record ProfitRateDisclosureResponse(
        String disclosureId,
        String caseId,
        long costPriceMinor,
        long markupMinor,
        long totalSaleMinor,
        long profitRateBps,
        String currency,
        String shariaRuleVersion,
        boolean assetOwnershipVerified,
        boolean immutableBeforeAcceptance,
        String disclosureDigest,
        Instant disclosedAt
    ) {
        public static ProfitRateDisclosureResponse from(
            com.masrufi.framework.application.murabaha.MurabahaJourneyService.ProfitRateDisclosureResult r
        ) {
            return new ProfitRateDisclosureResponse(
                r.disclosureId(),
                r.caseId(),
                r.costPriceMinor(),
                r.markupMinor(),
                r.totalSaleMinor(),
                r.profitRateBps(),
                r.currency(),
                r.shariaRuleVersion(),
                r.assetOwnershipVerified(),
                r.immutableBeforeAcceptance(),
                r.disclosureDigest(),
                r.disclosedAt()
            );
        }
    }

    public record MurabahaCaseResponse(
        String caseId,
        String mandateId,
        String customerId,
        String assetCategory,
        String assetDescription,
        String supplierRef,
        long costPriceMinor,
        long markupMinor,
        long totalSaleMinor,
        String currency,
        int installmentCount,
        String shariaRuleVersion,
        MurabahaCaseStatus status,
        String assetAcquisitionRef,
        boolean financierAssetOwned,
        String assetOwnershipEvidenceRef,
        Instant assetOwnershipRecordedAt,
        String humanSignerId,
        String signatureReference,
        boolean humanSignatureRecorded,
        long outstandingBalanceMinor,
        long accruedInterestMinor,
        long charityDonationTotalMinor,
        Long settlementAmountMinor,
        long earlySettlementPenaltyMinor,
        List<String> screeningNotes,
        List<InstallmentItem> installments
    ) {
        public static MurabahaCaseResponse from(MurabahaFinancingCase financingCase) {
            return new MurabahaCaseResponse(
                financingCase.getCaseId(),
                financingCase.getMandateId(),
                financingCase.getCustomerId(),
                financingCase.getAssetCategory(),
                financingCase.getAssetDescription(),
                financingCase.getSupplierRef(),
                financingCase.getCostPriceMinor(),
                financingCase.getMarkupMinor(),
                financingCase.getTotalSaleMinor(),
                financingCase.getCurrency(),
                financingCase.getInstallmentCount(),
                financingCase.getShariaRuleVersion(),
                financingCase.getStatus(),
                financingCase.getAssetAcquisitionRef(),
                financingCase.isFinancierAssetOwned(),
                financingCase.getAssetOwnershipEvidenceRef(),
                financingCase.getAssetOwnershipRecordedAt(),
                financingCase.getHumanSignerId(),
                financingCase.getSignatureReference(),
                financingCase.isHumanSignatureRecorded(),
                financingCase.getOutstandingBalanceMinor(),
                financingCase.getAccruedInterestMinor(),
                financingCase.getCharityDonationTotalMinor(),
                financingCase.getSettlementAmountMinor(),
                financingCase.getSettlementPenaltyMinor(),
                financingCase.getScreeningNotes(),
                financingCase.getInstallments().stream().map(InstallmentItem::from).toList()
            );
        }
    }

    public record OutboxEventView(
        String ceId,
        String ceType,
        String ceSpecVersion,
        String ceSource,
        Instant ceTime,
        String traceparent,
        String mandateId,
        String topic,
        String partitionKey,
        String payloadJson,
        Instant confirmedAt
    ) {
        public static OutboxEventView from(MurabahaOutboxEvent event) {
            return new OutboxEventView(
                event.ceId(),
                event.ceType(),
                event.ceSpecVersion(),
                event.ceSource(),
                event.ceTime(),
                event.traceparent(),
                event.mandateId(),
                event.topic(),
                event.partitionKey(),
                event.payloadJson(),
                event.confirmedAt()
            );
        }
    }

    public record OutboxSnapshotResponse(
        List<OutboxEventView> events
    ) {}

    public record KillSwitchReasonRequest(
        @NotBlank @Size(max = 500) String reason
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AgentKillSwitchResponse(
        String agentId,
        boolean engaged,
        String reason,
        String engagedBy,
        Instant engagedAt,
        String releasedBy,
        Instant releasedAt
    ) {
        public static AgentKillSwitchResponse from(AgentKillSwitch killSwitch) {
            return new AgentKillSwitchResponse(
                killSwitch.getAgentId(),
                killSwitch.isEngaged(),
                killSwitch.getReason(),
                killSwitch.getEngagedBy(),
                killSwitch.getEngagedAt(),
                killSwitch.getReleasedBy(),
                killSwitch.getReleasedAt()
            );
        }
    }
}
