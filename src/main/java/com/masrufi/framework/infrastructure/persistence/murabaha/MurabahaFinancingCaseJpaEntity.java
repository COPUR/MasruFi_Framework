package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.infrastructure.persistence.audit.ComplianceAuditEntityListener;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import java.time.Instant;
import org.springframework.data.domain.Persistable;

@Entity
@EntityListeners(ComplianceAuditEntityListener.class)
@Table(name = "msf_murabaha_cases")
public class MurabahaFinancingCaseJpaEntity implements Persistable<String> {

    @Id
    @Column(name = "case_id", length = 64, nullable = false)
    private String caseId;

    @Column(name = "mandate_id", length = 64, nullable = false)
    private String mandateId;

    @Column(name = "customer_id", length = 64, nullable = false)
    private String customerId;

    @Column(name = "asset_category", length = 128, nullable = false)
    private String assetCategory;

    @Column(name = "asset_description", length = 1000, nullable = false)
    private String assetDescription;

    @Column(name = "supplier_ref", length = 64, nullable = false)
    private String supplierRef;

    @Column(name = "cost_price_minor", nullable = false)
    private long costPriceMinor;

    @Column(name = "markup_minor", nullable = false)
    private long markupMinor;

    @Column(name = "total_sale_minor", nullable = false)
    private long totalSaleMinor;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "installment_count", nullable = false)
    private int installmentCount;

    @Column(name = "sharia_rule_version", length = 64, nullable = false)
    private String shariaRuleVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 48, nullable = false)
    private MurabahaCaseStatus status;

    @Column(name = "screening_notes_json", length = 4000, nullable = false)
    private String screeningNotesJson;

    @Column(name = "asset_acquisition_ref", length = 128)
    private String assetAcquisitionRef;

    @Column(name = "human_signer_id", length = 64)
    private String humanSignerId;

    @Column(name = "signature_reference", length = 128)
    private String signatureReference;

    @Column(name = "signed_at")
    private Instant signedAt;

    @Column(name = "human_signature_recorded", nullable = false)
    private boolean humanSignatureRecorded;

    @Column(name = "installments_json", length = 16000, nullable = false)
    private String installmentsJson;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Column(name = "settlement_amount_minor")
    private Long settlementAmountMinor;

    @Column(name = "settlement_penalty_minor", nullable = false)
    private long settlementPenaltyMinor;

    @Column(name = "early_settlement", nullable = false)
    private boolean earlySettlement;

    @Column(name = "markup_amended_at")
    private Instant markupAmendedAt;

    @Column(name = "markup_amendment_count", nullable = false)
    private int markupAmendmentCount;

    @Column(name = "financier_asset_owned", nullable = false)
    private boolean financierAssetOwned;

    @Column(name = "asset_ownership_recorded_at")
    private Instant assetOwnershipRecordedAt;

    @Column(name = "asset_ownership_evidence_ref", length = 128)
    private String assetOwnershipEvidenceRef;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Transient
    private boolean isNew;

    protected MurabahaFinancingCaseJpaEntity() {}

    public MurabahaFinancingCaseJpaEntity(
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
        String screeningNotesJson,
        String assetAcquisitionRef,
        String humanSignerId,
        String signatureReference,
        Instant signedAt,
        boolean humanSignatureRecorded,
        String installmentsJson,
        Instant settledAt,
        Long settlementAmountMinor,
        long settlementPenaltyMinor,
        boolean earlySettlement,
        long version,
        boolean isNew
    ) {
        this(
            caseId, mandateId, customerId, assetCategory, assetDescription, supplierRef,
            costPriceMinor, markupMinor, totalSaleMinor, currency, installmentCount,
            shariaRuleVersion, status, screeningNotesJson, assetAcquisitionRef, humanSignerId,
            signatureReference, signedAt, humanSignatureRecorded, installmentsJson,
            settledAt, settlementAmountMinor, settlementPenaltyMinor, earlySettlement,
            null, 0, version, isNew
        );
    }

    public MurabahaFinancingCaseJpaEntity(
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
        String screeningNotesJson,
        String assetAcquisitionRef,
        String humanSignerId,
        String signatureReference,
        Instant signedAt,
        boolean humanSignatureRecorded,
        String installmentsJson,
        Instant settledAt,
        Long settlementAmountMinor,
        long settlementPenaltyMinor,
        boolean earlySettlement,
        Instant markupAmendedAt,
        int markupAmendmentCount,
        long version,
        boolean isNew
    ) {
        this(
            caseId, mandateId, customerId, assetCategory, assetDescription, supplierRef,
            costPriceMinor, markupMinor, totalSaleMinor, currency, installmentCount,
            shariaRuleVersion, status, screeningNotesJson, assetAcquisitionRef, humanSignerId,
            signatureReference, signedAt, humanSignatureRecorded, installmentsJson,
            settledAt, settlementAmountMinor, settlementPenaltyMinor, earlySettlement,
            markupAmendedAt, markupAmendmentCount, false, null, null, version, isNew
        );
    }

    public MurabahaFinancingCaseJpaEntity(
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
        String screeningNotesJson,
        String assetAcquisitionRef,
        String humanSignerId,
        String signatureReference,
        Instant signedAt,
        boolean humanSignatureRecorded,
        String installmentsJson,
        Instant settledAt,
        Long settlementAmountMinor,
        long settlementPenaltyMinor,
        boolean earlySettlement,
        Instant markupAmendedAt,
        int markupAmendmentCount,
        boolean financierAssetOwned,
        Instant assetOwnershipRecordedAt,
        String assetOwnershipEvidenceRef,
        long version,
        boolean isNew
    ) {
        this.caseId = caseId;
        this.mandateId = mandateId;
        this.customerId = customerId;
        this.assetCategory = assetCategory;
        this.assetDescription = assetDescription;
        this.supplierRef = supplierRef;
        this.costPriceMinor = costPriceMinor;
        this.markupMinor = markupMinor;
        this.totalSaleMinor = totalSaleMinor;
        this.currency = currency;
        this.installmentCount = installmentCount;
        this.shariaRuleVersion = shariaRuleVersion;
        this.status = status;
        this.screeningNotesJson = screeningNotesJson;
        this.assetAcquisitionRef = assetAcquisitionRef;
        this.humanSignerId = humanSignerId;
        this.signatureReference = signatureReference;
        this.signedAt = signedAt;
        this.humanSignatureRecorded = humanSignatureRecorded;
        this.installmentsJson = installmentsJson;
        this.settledAt = settledAt;
        this.settlementAmountMinor = settlementAmountMinor;
        this.settlementPenaltyMinor = settlementPenaltyMinor;
        this.earlySettlement = earlySettlement;
        this.markupAmendedAt = markupAmendedAt;
        this.markupAmendmentCount = markupAmendmentCount;
        this.financierAssetOwned = financierAssetOwned;
        this.assetOwnershipRecordedAt = assetOwnershipRecordedAt;
        this.assetOwnershipEvidenceRef = assetOwnershipEvidenceRef;
        this.version = version;
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return caseId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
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

    public String getScreeningNotesJson() {
        return screeningNotesJson;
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

    public String getInstallmentsJson() {
        return installmentsJson;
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
}
