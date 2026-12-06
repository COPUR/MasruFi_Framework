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
    private final long markupMinor;
    private final long totalSaleMinor;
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
    private long version;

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
        financingCase.version = version;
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

    public void prepareContract(String assetAcquisitionRef) {
        if (status != MurabahaCaseStatus.SHARIA_APPROVED) {
            throw new MurabahaStateConflictException(
                "sharia_approval_required",
                "Sharia screening must be APPROVED before contract preparation"
            );
        }
        this.assetAcquisitionRef = requireNonBlank(assetAcquisitionRef, "assetAcquisitionRef");
        this.status = MurabahaCaseStatus.PENDING_HUMAN_SIGNATURE;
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

    public long getVersion() {
        return version;
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
