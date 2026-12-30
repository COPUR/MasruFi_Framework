package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.infrastructure.persistence.audit.ComplianceAuditEntityListener;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/**
 * Persisted pre-sale institution asset ownership receipt with @Version optimistic locking (MSF-43).
 */
@Entity
@EntityListeners(ComplianceAuditEntityListener.class)
@Table(name = "msf_murabaha_asset_ownership_receipts")
public class AssetOwnershipReceiptJpaEntity {

    @Id
    @Column(name = "receipt_id", length = 64, nullable = false)
    private String receiptId;

    @Column(name = "case_id", length = 64, nullable = false, unique = true)
    private String caseId;

    @Column(name = "supplier_ref", length = 128, nullable = false)
    private String supplierRef;

    @Column(name = "acquisition_ref", length = 128, nullable = false)
    private String acquisitionRef;

    @Column(name = "ownership_evidence_ref", length = 128, nullable = false)
    private String ownershipEvidenceRef;

    @Column(name = "verified", nullable = false)
    private boolean verified;

    @Column(name = "sharia_rule_version", length = 64, nullable = false)
    private String shariaRuleVersion;

    @Column(name = "receipt_digest", length = 64, nullable = false)
    private String receiptDigest;

    @Column(name = "verified_at", nullable = false)
    private Instant verifiedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected AssetOwnershipReceiptJpaEntity() {}

    public AssetOwnershipReceiptJpaEntity(
        String receiptId,
        String caseId,
        String supplierRef,
        String acquisitionRef,
        String ownershipEvidenceRef,
        boolean verified,
        String shariaRuleVersion,
        String receiptDigest,
        Instant verifiedAt
    ) {
        this.receiptId = receiptId;
        this.caseId = caseId;
        this.supplierRef = supplierRef;
        this.acquisitionRef = acquisitionRef;
        this.ownershipEvidenceRef = ownershipEvidenceRef;
        this.verified = verified;
        this.shariaRuleVersion = shariaRuleVersion;
        this.receiptDigest = receiptDigest;
        this.verifiedAt = verifiedAt;
    }

    public void recordReverification(String updatedDigest, Instant reverifiedAt) {
        if (updatedDigest == null || updatedDigest.isBlank()) {
            throw new IllegalArgumentException("updatedDigest must not be blank");
        }
        if (reverifiedAt == null) {
            throw new IllegalArgumentException("reverifiedAt must not be null");
        }
        this.receiptDigest = updatedDigest;
        this.verifiedAt = reverifiedAt;
    }

    public String getReceiptId() {
        return receiptId;
    }

    public String getCaseId() {
        return caseId;
    }

    public String getSupplierRef() {
        return supplierRef;
    }

    public String getAcquisitionRef() {
        return acquisitionRef;
    }

    public String getOwnershipEvidenceRef() {
        return ownershipEvidenceRef;
    }

    public boolean isVerified() {
        return verified;
    }

    public String getShariaRuleVersion() {
        return shariaRuleVersion;
    }

    public String getReceiptDigest() {
        return receiptDigest;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public long getVersion() {
        return version;
    }
}
