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
 * Immutable pre-acceptance Murabaha profit-rate disclosure with @Version optimistic locking (MSF-71).
 */
@Entity
@EntityListeners(ComplianceAuditEntityListener.class)
@Table(name = "msf_murabaha_profit_rate_disclosures")
public class ProfitRateDisclosureJpaEntity {

    @Id
    @Column(name = "disclosure_id", length = 64, nullable = false)
    private String disclosureId;

    @Column(name = "case_id", length = 64, nullable = false, unique = true)
    private String caseId;

    @Column(name = "cost_price_minor", nullable = false)
    private long costPriceMinor;

    @Column(name = "markup_minor", nullable = false)
    private long markupMinor;

    @Column(name = "total_sale_minor", nullable = false)
    private long totalSaleMinor;

    @Column(name = "profit_rate_bps", nullable = false)
    private long profitRateBps;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "sharia_rule_version", length = 64, nullable = false)
    private String shariaRuleVersion;

    @Column(name = "asset_ownership_verified", nullable = false)
    private boolean assetOwnershipVerified;

    @Column(name = "disclosure_digest", length = 64, nullable = false)
    private String disclosureDigest;

    @Column(name = "disclosed_at", nullable = false)
    private Instant disclosedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected ProfitRateDisclosureJpaEntity() {}

    public ProfitRateDisclosureJpaEntity(
        String disclosureId,
        String caseId,
        long costPriceMinor,
        long markupMinor,
        long totalSaleMinor,
        long profitRateBps,
        String currency,
        String shariaRuleVersion,
        boolean assetOwnershipVerified,
        String disclosureDigest,
        Instant disclosedAt
    ) {
        this.disclosureId = disclosureId;
        this.caseId = caseId;
        this.costPriceMinor = costPriceMinor;
        this.markupMinor = markupMinor;
        this.totalSaleMinor = totalSaleMinor;
        this.profitRateBps = profitRateBps;
        this.currency = currency;
        this.shariaRuleVersion = shariaRuleVersion;
        this.assetOwnershipVerified = assetOwnershipVerified;
        this.disclosureDigest = disclosureDigest;
        this.disclosedAt = disclosedAt;
    }

    public void recordReaffirmation(Instant reaffirmedAt) {
        if (reaffirmedAt == null) {
            throw new IllegalArgumentException("reaffirmedAt must not be null");
        }
        this.disclosedAt = reaffirmedAt;
    }

    public String getDisclosureId() {
        return disclosureId;
    }

    public String getCaseId() {
        return caseId;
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

    public long getProfitRateBps() {
        return profitRateBps;
    }

    public String getCurrency() {
        return currency;
    }

    public String getShariaRuleVersion() {
        return shariaRuleVersion;
    }

    public boolean isAssetOwnershipVerified() {
        return assetOwnershipVerified;
    }

    public String getDisclosureDigest() {
        return disclosureDigest;
    }

    public Instant getDisclosedAt() {
        return disclosedAt;
    }

    public long getVersion() {
        return version;
    }
}
