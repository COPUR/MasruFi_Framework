package com.masrufi.framework.infrastructure.persistence.orchestration;

import com.masrufi.framework.application.contracts.IslamicContractType;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestrationStatus;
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
@Table(name = "msf_product_orchestrations")
public class ShariaProductOrchestrationJpaEntity implements Persistable<String> {

    @Id
    @Column(name = "orchestration_id", length = 64, nullable = false)
    private String orchestrationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "contract_type", length = 32, nullable = false)
    private IslamicContractType contractType;

    @Column(name = "sharia_standard", length = 64, nullable = false)
    private String shariaStandard;

    @Column(name = "customer_id", length = 64, nullable = false)
    private String customerId;

    @Column(name = "mandate_id", length = 64, nullable = false)
    private String mandateId;

    @Column(name = "asset_category", length = 64, nullable = false)
    private String assetCategory;

    @Column(name = "asset_description", length = 1000, nullable = false)
    private String assetDescription;

    @Column(name = "principal_minor", nullable = false)
    private long principalMinor;

    @Column(name = "profit_or_rental_minor", nullable = false)
    private long profitOrRentalMinor;

    @Column(name = "total_obligation_minor", nullable = false)
    private long totalObligationMinor;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "sharia_rule_version", length = 64, nullable = false)
    private String shariaRuleVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 32, nullable = false)
    private ShariaProductOrchestrationStatus status;

    @Column(name = "compliance_notes_json", length = 4000, nullable = false)
    private String complianceNotesJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "booked_at")
    private Instant bookedAt;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Column(name = "reversed_at")
    private Instant reversedAt;

    @Column(name = "reversal_reason", length = 512)
    private String reversalReason;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Transient
    private boolean isNew;

    protected ShariaProductOrchestrationJpaEntity() {}

    public ShariaProductOrchestrationJpaEntity(
        String orchestrationId,
        IslamicContractType contractType,
        String shariaStandard,
        String customerId,
        String mandateId,
        String assetCategory,
        String assetDescription,
        long principalMinor,
        long profitOrRentalMinor,
        long totalObligationMinor,
        String currency,
        String shariaRuleVersion,
        ShariaProductOrchestrationStatus status,
        String complianceNotesJson,
        Instant createdAt,
        Instant updatedAt,
        Instant bookedAt,
        Instant settledAt,
        Instant reversedAt,
        String reversalReason,
        long version,
        boolean isNew
    ) {
        this.orchestrationId = orchestrationId;
        this.contractType = contractType;
        this.shariaStandard = shariaStandard;
        this.customerId = customerId;
        this.mandateId = mandateId;
        this.assetCategory = assetCategory;
        this.assetDescription = assetDescription;
        this.principalMinor = principalMinor;
        this.profitOrRentalMinor = profitOrRentalMinor;
        this.totalObligationMinor = totalObligationMinor;
        this.currency = currency;
        this.shariaRuleVersion = shariaRuleVersion;
        this.status = status;
        this.complianceNotesJson = complianceNotesJson;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.bookedAt = bookedAt;
        this.settledAt = settledAt;
        this.reversedAt = reversedAt;
        this.reversalReason = reversalReason;
        this.version = version;
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return orchestrationId;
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

    public String getOrchestrationId() {
        return orchestrationId;
    }

    public IslamicContractType getContractType() {
        return contractType;
    }

    public String getShariaStandard() {
        return shariaStandard;
    }

    public String getCustomerId() {
        return customerId;
    }

    public String getMandateId() {
        return mandateId;
    }

    public String getAssetCategory() {
        return assetCategory;
    }

    public String getAssetDescription() {
        return assetDescription;
    }

    public long getPrincipalMinor() {
        return principalMinor;
    }

    public long getProfitOrRentalMinor() {
        return profitOrRentalMinor;
    }

    public long getTotalObligationMinor() {
        return totalObligationMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public String getShariaRuleVersion() {
        return shariaRuleVersion;
    }

    public ShariaProductOrchestrationStatus getStatus() {
        return status;
    }

    public String getComplianceNotesJson() {
        return complianceNotesJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getBookedAt() {
        return bookedAt;
    }

    public Instant getSettledAt() {
        return settledAt;
    }

    public Instant getReversedAt() {
        return reversedAt;
    }

    public String getReversalReason() {
        return reversalReason;
    }

    public long getVersion() {
        return version;
    }
}
