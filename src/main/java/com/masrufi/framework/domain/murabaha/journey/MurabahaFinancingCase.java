package com.masrufi.framework.domain.murabaha.journey;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Pure domain aggregate for the MSF-J1 (LN-19) Murabaha financing lifecycle.
 */
public class MurabahaFinancingCase {

    private final String caseId;
    private final String mandateId;
    private final String customerId;
    private final String assetCategory;
    private final String assetDescription;
    private final String supplierRef;
    private final long costPriceMinor;
    private long markupMinor;
    private long totalSaleMinor;
    private final String currency;
    private final int installmentCount;
    private final String shariaRuleVersion;

    private MurabahaCaseStatus status;
    private List<String> screeningNotes = List.of();
    private String assetAcquisitionRef;
    private String humanSignerId;
    private String signatureReference;
    private Instant signedAt;
    private boolean humanSignatureRecorded;
    private List<MurabahaInstallment> installments = List.of();
    private Instant settledAt;
    private Long settlementAmountMinor;
    private long settlementPenaltyMinor;
    private boolean earlySettlement;
    private Instant markupAmendedAt;
    private int markupAmendmentCount;
    private boolean financierAssetOwned;
    private Instant assetOwnershipRecordedAt;
    private String assetOwnershipEvidenceRef;
    private long version;
    private boolean newEntity = true;

    private MurabahaFinancingCase(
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
        String shariaRuleVersion
    ) {
        if (costPriceMinor <= 0 || markupMinor < 0) {
            throw new IllegalArgumentException("costPriceMinor must be positive and markupMinor non-negative");
        }
        if (installmentCount <= 0) {
            throw new IllegalArgumentException("installmentCount must be positive");
        }
        this.caseId = requireNonBlank(caseId, "caseId");
        this.mandateId = requireNonBlank(mandateId, "mandateId");
        this.customerId = requireNonBlank(customerId, "customerId");
        this.assetCategory = requireNonBlank(assetCategory, "assetCategory");
        this.assetDescription = requireNonBlank(assetDescription, "assetDescription");
        this.supplierRef = requireNonBlank(supplierRef, "supplierRef");
        this.costPriceMinor = costPriceMinor;
        this.markupMinor = markupMinor;
        this.totalSaleMinor = Math.addExact(costPriceMinor, markupMinor);
        this.currency = requireNonBlank(currency, "currency");
        this.installmentCount = installmentCount;
        this.shariaRuleVersion = requireNonBlank(shariaRuleVersion, "shariaRuleVersion");
        this.status = MurabahaCaseStatus.REQUESTED;
    }

    public static MurabahaFinancingCase request(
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
        String shariaRuleVersion
    ) {
        return new MurabahaFinancingCase(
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
            shariaRuleVersion
        );
    }

    public static MurabahaFinancingCase rehydrate(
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
        long version
    ) {
        return rehydrate(
            caseId, mandateId, customerId, assetCategory, assetDescription, supplierRef,
            costPriceMinor, markupMinor, currency, installmentCount, shariaRuleVersion,
            status, screeningNotes, assetAcquisitionRef, humanSignerId, signatureReference,
            signedAt, humanSignatureRecorded, installments, null, null, 0L, false, version
        );
    }

    public static MurabahaFinancingCase rehydrate(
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
        Instant settledAt,
        Long settlementAmountMinor,
        long settlementPenaltyMinor,
        boolean earlySettlement,
        long version
    ) {
        return rehydrate(
            caseId, mandateId, customerId, assetCategory, assetDescription, supplierRef,
            costPriceMinor, markupMinor, currency, installmentCount, shariaRuleVersion,
            status, screeningNotes, assetAcquisitionRef, humanSignerId, signatureReference,
            signedAt, humanSignatureRecorded, installments, settledAt, settlementAmountMinor,
            settlementPenaltyMinor, earlySettlement, null, 0, version
        );
    }

    public static MurabahaFinancingCase rehydrate(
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
        Instant settledAt,
        Long settlementAmountMinor,
        long settlementPenaltyMinor,
        boolean earlySettlement,
        Instant markupAmendedAt,
        int markupAmendmentCount,
        long version
    ) {
        return rehydrate(
            caseId, mandateId, customerId, assetCategory, assetDescription, supplierRef,
            costPriceMinor, markupMinor, currency, installmentCount, shariaRuleVersion,
            status, screeningNotes, assetAcquisitionRef, humanSignerId, signatureReference,
            signedAt, humanSignatureRecorded, installments, settledAt, settlementAmountMinor,
            settlementPenaltyMinor, earlySettlement, markupAmendedAt, markupAmendmentCount,
            false, null, null, version
        );
    }

    public static MurabahaFinancingCase rehydrate(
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
        Instant settledAt,
        Long settlementAmountMinor,
        long settlementPenaltyMinor,
        boolean earlySettlement,
        Instant markupAmendedAt,
        int markupAmendmentCount,
        boolean financierAssetOwned,
        Instant assetOwnershipRecordedAt,
        String assetOwnershipEvidenceRef,
        long version
    ) {
        MurabahaFinancingCase financingCase = new MurabahaFinancingCase(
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
            shariaRuleVersion
        );
        financingCase.status = Objects.requireNonNull(status, "status must not be null");
        financingCase.screeningNotes = screeningNotes == null ? List.of() : List.copyOf(screeningNotes);
        financingCase.assetAcquisitionRef = assetAcquisitionRef;
        financingCase.humanSignerId = humanSignerId;
        financingCase.signatureReference = signatureReference;
        financingCase.signedAt = signedAt;
        financingCase.humanSignatureRecorded = humanSignatureRecorded;
        financingCase.installments = installments == null ? List.of() : List.copyOf(installments);
        financingCase.settledAt = settledAt;
        financingCase.settlementAmountMinor = settlementAmountMinor;
        financingCase.settlementPenaltyMinor = settlementPenaltyMinor;
        financingCase.earlySettlement = earlySettlement;
        financingCase.markupAmendedAt = markupAmendedAt;
        financingCase.markupAmendmentCount = markupAmendmentCount;
        financingCase.financierAssetOwned = financierAssetOwned;
        financingCase.assetOwnershipRecordedAt = assetOwnershipRecordedAt;
        financingCase.assetOwnershipEvidenceRef = assetOwnershipEvidenceRef;
        financingCase.version = version;
        financingCase.newEntity = false;
        return financingCase;
    }

    public ShariaScreeningResult screen(
        ShariaBoardRuleCatalog catalog,
        boolean supplierOwnershipVerified,
        boolean fixedNonCompoundingPrice,
        Instant evaluatedAt
    ) {
        if (status != MurabahaCaseStatus.REQUESTED) {
            throw new MurabahaStateConflictException(
                "invalid_state_transition",
                "Case must be in REQUESTED state before screening"
            );
        }
        Objects.requireNonNull(catalog, "catalog must not be null");
        ShariaBoardRuleSet ruleSet = catalog.findByVersion(shariaRuleVersion)
            .orElseThrow(() -> new ShariaComplianceException(
                "Unknown Sharia board rule version: " + shariaRuleVersion
            ));

        ShariaScreeningResult result = ruleSet.evaluate(
            assetCategory,
            assetDescription,
            costPriceMinor,
            markupMinor,
            supplierOwnershipVerified,
            fixedNonCompoundingPrice,
            evaluatedAt
        );
        this.screeningNotes = result.reasons();
        this.status = result.approved()
            ? MurabahaCaseStatus.SHARIA_APPROVED
            : MurabahaCaseStatus.SHARIA_REJECTED;
        return result;
    }

    public void recordFinancierAssetOwnership(
        boolean financierOwned,
        String assetAcquisitionRef,
        String ownershipEvidenceRef,
        Instant recordedAt
    ) {
        Objects.requireNonNull(recordedAt, "recordedAt must not be null");
        if (status != MurabahaCaseStatus.SHARIA_APPROVED) {
            throw new MurabahaStateConflictException(
                "sharia_approval_required",
                "Sharia screening must be APPROVED before recording financier asset ownership"
            );
        }
        this.financierAssetOwned = financierOwned;
        this.assetOwnershipRecordedAt = recordedAt;
        this.assetOwnershipEvidenceRef = (ownershipEvidenceRef == null || ownershipEvidenceRef.isBlank())
            ? null
            : ownershipEvidenceRef.trim();
        if (financierOwned && assetAcquisitionRef != null && !assetAcquisitionRef.isBlank()) {
            this.assetAcquisitionRef = assetAcquisitionRef.trim();
        } else if (!financierOwned) {
            this.assetAcquisitionRef = null;
        }
    }

    public void prepareContract(String assetAcquisitionRef) {
        prepareContract(assetAcquisitionRef, true, false, Instant.now());
    }

    public void prepareContract(
        String requestedAssetAcquisitionRef,
        boolean ownershipCheckEnabled,
        boolean requirePriorStep,
        Instant evaluatedAt
    ) {
        Objects.requireNonNull(evaluatedAt, "evaluatedAt must not be null");
        if (status != MurabahaCaseStatus.SHARIA_APPROVED) {
            throw new MurabahaStateConflictException(
                "sharia_approval_required",
                "Sharia screening must be APPROVED before contract preparation"
            );
        }
        String resolvedAcquisitionRef = (requestedAssetAcquisitionRef != null && !requestedAssetAcquisitionRef.isBlank())
            ? requestedAssetAcquisitionRef.trim()
            : this.assetAcquisitionRef;
        if (ownershipCheckEnabled) {
            if (this.assetOwnershipRecordedAt != null && !this.financierAssetOwned) {
                throw new MurabahaStateConflictException(
                    "asset_ownership_required",
                    "Financier does not own the asset; Murabaha contract preparation blocked (bay' ma la yamlik)"
                );
            }
            if (requirePriorStep && !this.financierAssetOwned) {
                throw new MurabahaStateConflictException(
                    "asset_ownership_required",
                    "Financier asset ownership must be recorded prior to Murabaha contract preparation"
                );
            }
            if (!this.financierAssetOwned && (resolvedAcquisitionRef == null || resolvedAcquisitionRef.isBlank())) {
                throw new MurabahaStateConflictException(
                    "asset_ownership_required",
                    "Financier must own the asset before Murabaha contract preparation (bay' ma la yamlik)"
                );
            }
            if (!this.financierAssetOwned) {
                this.financierAssetOwned = true;
                this.assetOwnershipRecordedAt = evaluatedAt;
                if (this.assetOwnershipEvidenceRef == null) {
                    this.assetOwnershipEvidenceRef = resolvedAcquisitionRef;
                }
            } else if (resolvedAcquisitionRef == null || resolvedAcquisitionRef.isBlank()) {
                resolvedAcquisitionRef = (this.assetOwnershipEvidenceRef != null && !this.assetOwnershipEvidenceRef.isBlank())
                    ? this.assetOwnershipEvidenceRef
                    : "owned-" + this.caseId;
            }
        }
        this.assetAcquisitionRef = requireNonBlank(resolvedAcquisitionRef, "assetAcquisitionRef");
        this.status = MurabahaCaseStatus.PENDING_HUMAN_SIGNATURE;
    }

    /**
     * Asserts that the case has not crossed human signature or entered a terminal state.
     */
    public void assertPreSignatureMarkupAmendable() {
        if (status != MurabahaCaseStatus.REQUESTED
            && status != MurabahaCaseStatus.SHARIA_APPROVED
            && status != MurabahaCaseStatus.PENDING_HUMAN_SIGNATURE) {
            throw new MurabahaStateConflictException(
                "price_locked_after_signature",
                "Murabaha sale price and markup cannot change after signature or terminal transition (status="
                    + status + ")"
            );
        }
    }

    /**
     * Amends pre-signature Murabaha markup; once signed or terminal, price and markup are Sharia-locked.
     */
    public long amendMarkup(long newMarkupMinor, Instant amendedAt) {
        Objects.requireNonNull(amendedAt, "amendedAt must not be null");
        if (newMarkupMinor < 0) {
            throw new IllegalArgumentException("newMarkupMinor must be non-negative");
        }
        assertPreSignatureMarkupAmendable();
        long previousMarkup = this.markupMinor;
        this.markupMinor = newMarkupMinor;
        this.totalSaleMinor = Math.addExact(this.costPriceMinor, newMarkupMinor);
        this.markupAmendedAt = amendedAt;
        this.markupAmendmentCount = this.markupAmendmentCount + 1;
        return previousMarkup;
    }

    public void recordHumanSignature(
        String humanSignerId,
        String signatureReference,
        boolean approved,
        Instant signedAt
    ) {
        if (status != MurabahaCaseStatus.PENDING_HUMAN_SIGNATURE) {
            throw new MurabahaStateConflictException(
                "contract_not_pending_signature",
                "Case must be PENDING_HUMAN_SIGNATURE before human signature"
            );
        }
        this.humanSignerId = requireNonBlank(humanSignerId, "humanSignerId");
        this.signatureReference = requireNonBlank(signatureReference, "signatureReference");
        this.signedAt = Objects.requireNonNull(signedAt, "signedAt must not be null");
        this.humanSignatureRecorded = approved;
        this.status = approved
            ? MurabahaCaseStatus.CONTRACT_SIGNED
            : MurabahaCaseStatus.HITL_REJECTED;
    }

    public List<MurabahaInstallment> generateSchedule(LocalDate firstDueDate) {
        Objects.requireNonNull(firstDueDate, "firstDueDate must not be null");
        if (status != MurabahaCaseStatus.CONTRACT_SIGNED || !humanSignatureRecorded) {
            throw new MurabahaStateConflictException(
                "hitl_signature_required",
                "HITL human signature is mandatory before generating repayment schedule"
            );
        }
        long baseInstallment = totalSaleMinor / installmentCount;
        long remainder = totalSaleMinor % installmentCount;
        List<MurabahaInstallment> generated = new ArrayList<>(installmentCount);
        for (int i = 0; i < installmentCount; i++) {
            long amount = baseInstallment + (i < remainder ? 1L : 0L);
            generated.add(new MurabahaInstallment(i + 1, firstDueDate.plusMonths(i), amount, currency));
        }
        this.installments = List.copyOf(generated);
        this.status = MurabahaCaseStatus.SCHEDULE_ACTIVE;
        return this.installments;
    }

    /**
     * Cancels pre-signature cases when the delegating mandate is revoked; signed/finalized cases stay intact.
     */
    public boolean cancelOnMandateRevoked() {
        if (status == MurabahaCaseStatus.REQUESTED
            || status == MurabahaCaseStatus.SHARIA_APPROVED
            || status == MurabahaCaseStatus.PENDING_HUMAN_SIGNATURE) {
            this.status = MurabahaCaseStatus.CANCELLED;
            return true;
        }
        return false;
    }

    /**
     * Pays a scheduled instalment without interest or bank late-fee income; any late charge is segregated to charity.
     */
    public PaidInstallmentOutcome payInstallment(int installmentNumber, int daysLate, Instant paidAt) {
        Objects.requireNonNull(paidAt, "paidAt must not be null");
        if (daysLate < 0) {
            throw new IllegalArgumentException("daysLate must not be negative");
        }
        if (status != MurabahaCaseStatus.SCHEDULE_ACTIVE || !humanSignatureRecorded) {
            throw new MurabahaStateConflictException(
                "schedule_active_required",
                "Signed active repayment schedule is mandatory before paying an instalment"
            );
        }
        if (installmentNumber < 1 || installmentNumber > installments.size()) {
            throw new MurabahaStateConflictException(
                "installment_not_found",
                "Installment " + installmentNumber + " is outside scheduled range"
            );
        }
        List<MurabahaInstallment> updated = new ArrayList<>(installments);
        MurabahaInstallment target = updated.get(installmentNumber - 1);
        if ("PAID".equalsIgnoreCase(target.status())) {
            throw new MurabahaStateConflictException(
                "installment_already_paid",
                "Installment " + installmentNumber + " is already paid"
            );
        }
        long charityMinor = daysLate > 0 ? Math.min(5_000L, Math.max(1_000L, daysLate * 500L)) : 0L;
        updated.set(
            installmentNumber - 1,
            new MurabahaInstallment(
                target.installmentNumber(),
                target.dueDate(),
                target.amountMinor(),
                target.currency(),
                "PAID",
                charityMinor,
                paidAt
            )
        );
        this.installments = List.copyOf(updated);
        if (getOutstandingBalanceMinor() == 0L) {
            this.status = MurabahaCaseStatus.SETTLED;
            this.settledAt = paidAt;
            this.settlementAmountMinor = target.amountMinor();
            this.settlementPenaltyMinor = 0L;
            this.earlySettlement = false;
        }
        return new PaidInstallmentOutcome(
            installmentNumber,
            target.amountMinor(),
            target.amountMinor(),
            charityMinor,
            charityMinor,
            0L,
            0L,
            getOutstandingBalanceMinor(),
            currency,
            paidAt
        );
    }

    /**
     * Settles all remaining unpaid instalments at exact remaining principal+markup with zero early-settlement penalty.
     */
    public long settleEarly(ShariaBoardRuleCatalog catalog, String ruleVersion, Instant settledAt) {
        Objects.requireNonNull(catalog, "catalog must not be null");
        Objects.requireNonNull(settledAt, "settledAt must not be null");
        if (status != MurabahaCaseStatus.SCHEDULE_ACTIVE || !humanSignatureRecorded) {
            throw new MurabahaStateConflictException(
                "schedule_active_required",
                "Signed active repayment schedule is mandatory before early settlement"
            );
        }
        String effectiveRule = (ruleVersion == null || ruleVersion.isBlank()) ? shariaRuleVersion : ruleVersion;
        ShariaBoardRuleSet ruleSet = catalog.findByVersion(effectiveRule)
            .orElseThrow(() -> new ShariaComplianceException("Unknown Sharia board rule version: " + effectiveRule));
        if (ruleSet.boardApprovalStatus() != ShariaBoardRuleSet.BoardApprovalStatus.APPROVED
            || !ruleSet.requireFixedNonCompoundingPrice()) {
            throw new ShariaComplianceException("Sharia rule version does not permit riba-free settlement: " + effectiveRule);
        }
        long remainingMinor = getOutstandingBalanceMinor();
        List<MurabahaInstallment> updated = new ArrayList<>(installments.size());
        for (MurabahaInstallment inst : installments) {
            if ("PAID".equalsIgnoreCase(inst.status())) {
                updated.add(inst);
            } else {
                updated.add(new MurabahaInstallment(
                    inst.installmentNumber(),
                    inst.dueDate(),
                    inst.amountMinor(),
                    inst.currency(),
                    "PAID",
                    inst.charityDonationMinor(),
                    settledAt
                ));
            }
        }
        this.installments = List.copyOf(updated);
        this.settledAt = settledAt;
        this.settlementAmountMinor = remainingMinor;
        this.settlementPenaltyMinor = 0L;
        this.earlySettlement = true;
        this.status = MurabahaCaseStatus.SETTLED;
        return remainingMinor;
    }

    /**
     * Applies a partial instalment payment and regenerates all remaining monthly instalments
     * without altering the total contracted profit (markupMinor) or totalSaleMinor.
     */
    public PartialPaymentScheduleOutcome regenerateScheduleAfterPartialPayment(
        int installmentNumber,
        long partialAmountMinor,
        Instant paidAt
    ) {
        Objects.requireNonNull(paidAt, "paidAt must not be null");
        if (status != MurabahaCaseStatus.SCHEDULE_ACTIVE || !humanSignatureRecorded) {
            throw new MurabahaStateConflictException(
                "schedule_active_required",
                "Signed active repayment schedule is mandatory before regenerating schedule"
            );
        }
        if (installmentNumber < 1 || installmentNumber > installments.size()) {
            throw new MurabahaStateConflictException(
                "installment_not_found",
                "Installment " + installmentNumber + " is outside scheduled range"
            );
        }
        MurabahaInstallment target = installments.get(installmentNumber - 1);
        if ("PAID".equalsIgnoreCase(target.status()) || "PARTIALLY_PAID".equalsIgnoreCase(target.status())) {
            throw new MurabahaStateConflictException(
                "installment_already_paid",
                "Installment " + installmentNumber + " is already settled or partially paid"
            );
        }
        if (partialAmountMinor <= 0L || partialAmountMinor >= target.amountMinor()) {
            throw new IllegalArgumentException(
                "partialAmountMinor must be > 0 and strictly less than scheduled instalment amount " + target.amountMinor()
            );
        }

        List<MurabahaInstallment> updated = new ArrayList<>(installments);
        updated.set(
            installmentNumber - 1,
            new MurabahaInstallment(
                target.installmentNumber(),
                target.dueDate(),
                partialAmountMinor,
                target.currency(),
                "PARTIALLY_PAID",
                0L,
                paidAt
            )
        );

        List<Integer> remainingIndices = new ArrayList<>();
        long alreadySettledMinor = 0L;
        for (int i = 0; i < updated.size(); i++) {
            MurabahaInstallment inst = updated.get(i);
            if ("PAID".equalsIgnoreCase(inst.status()) || "PARTIALLY_PAID".equalsIgnoreCase(inst.status())) {
                alreadySettledMinor += inst.amountMinor();
            } else {
                remainingIndices.add(i);
            }
        }

        long remainingBalanceMinor = Math.subtractExact(totalSaleMinor, alreadySettledMinor);
        if (remainingIndices.isEmpty()) {
            updated.add(
                new MurabahaInstallment(
                    updated.size() + 1,
                    target.dueDate().plusMonths(1),
                    remainingBalanceMinor,
                    currency,
                    "DUE",
                    0L,
                    null
                )
            );
        } else {
            int remainingCount = remainingIndices.size();
            long base = remainingBalanceMinor / remainingCount;
            long remainder = remainingBalanceMinor % remainingCount;
            for (int j = 0; j < remainingCount; j++) {
                int idx = remainingIndices.get(j);
                MurabahaInstallment existing = updated.get(idx);
                long newAmount = base + (j < remainder ? 1L : 0L);
                updated.set(
                    idx,
                    new MurabahaInstallment(
                        existing.installmentNumber(),
                        existing.dueDate(),
                        newAmount,
                        existing.currency(),
                        "DUE",
                        existing.charityDonationMinor(),
                        null
                    )
                );
            }
        }

        this.installments = List.copyOf(updated);
        return new PartialPaymentScheduleOutcome(
            installmentNumber,
            partialAmountMinor,
            markupMinor,
            totalSaleMinor,
            getOutstandingBalanceMinor(),
            remainingIndices.isEmpty() ? 1 : remainingIndices.size(),
            this.installments,
            currency,
            paidAt
        );
    }

    public long getOutstandingBalanceMinor() {
        if (status == MurabahaCaseStatus.SETTLED) {
            return 0L;
        }
        if (installments.isEmpty()) {
            return totalSaleMinor;
        }
        long sum = 0L;
        for (MurabahaInstallment inst : installments) {
            if (!"PAID".equalsIgnoreCase(inst.status()) && !"PARTIALLY_PAID".equalsIgnoreCase(inst.status())) {
                sum += inst.amountMinor();
            }
        }
        return sum;
    }

    public long getAccruedInterestMinor() {
        return 0L;
    }

    public long getCharityDonationTotalMinor() {
        long sum = 0L;
        for (MurabahaInstallment inst : installments) {
            sum += inst.charityDonationMinor();
        }
        return sum;
    }

    public record PartialPaymentScheduleOutcome(
        int installmentNumber,
        long partialAmountPaidMinor,
        long totalContractedProfitMinor,
        long totalSaleMinor,
        long outstandingBalanceMinor,
        int remainingInstallmentCount,
        List<MurabahaInstallment> regeneratedSchedule,
        String currency,
        Instant regeneratedAt
    ) {}

    public record PaidInstallmentOutcome(
        int installmentNumber,
        long amountDueMinor,
        long amountPaidMinor,
        long lateChargeMinor,
        long charityDonationMinor,
        long servicerIncomeMinor,
        long interestAccruedMinor,
        long outstandingBalanceMinor,
        String currency,
        Instant paidAt
    ) {}

    public String getCaseId() {
        return caseId;
    }

    public String getMandateId() {
        return mandateId;
    }

    public String getCustomerId() {
        return customerId;
    }

    public String getAssetCategory() {
        return assetCategory;
    }

    public String getAssetDescription() {
        return assetDescription;
    }

    public String getSupplierRef() {
        return supplierRef;
    }

    public long getCostPriceMinor() {
        return costPriceMinor;
    }

    public long getMarkupMinor() {
        return markupMinor;
    }

    public long getTotalSaleMinor() {
        return totalSaleMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public int getInstallmentCount() {
        return installmentCount;
    }

    public String getShariaRuleVersion() {
        return shariaRuleVersion;
    }

    public MurabahaCaseStatus getStatus() {
        return status;
    }

    public List<String> getScreeningNotes() {
        return screeningNotes;
    }

    public String getAssetAcquisitionRef() {
        return assetAcquisitionRef;
    }

    public String getHumanSignerId() {
        return humanSignerId;
    }

    public String getSignatureReference() {
        return signatureReference;
    }

    public Instant getSignedAt() {
        return signedAt;
    }

    public boolean isHumanSignatureRecorded() {
        return humanSignatureRecorded;
    }

    public List<MurabahaInstallment> getInstallments() {
        return installments;
    }

    public Instant getSettledAt() {
        return settledAt;
    }

    public Long getSettlementAmountMinor() {
        return settlementAmountMinor;
    }

    public long getSettlementPenaltyMinor() {
        return settlementPenaltyMinor;
    }

    public boolean isEarlySettlement() {
        return earlySettlement;
    }

    public Instant getMarkupAmendedAt() {
        return markupAmendedAt;
    }

    public int getMarkupAmendmentCount() {
        return markupAmendmentCount;
    }

    public boolean isFinancierAssetOwned() {
        return financierAssetOwned;
    }

    public Instant getAssetOwnershipRecordedAt() {
        return assetOwnershipRecordedAt;
    }

    public String getAssetOwnershipEvidenceRef() {
        return assetOwnershipEvidenceRef;
    }

    public long getVersion() {
        return version;
    }

    public boolean isNewEntity() {
        return newEntity;
    }

    public void markPersisted() {
        this.newEntity = false;
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
