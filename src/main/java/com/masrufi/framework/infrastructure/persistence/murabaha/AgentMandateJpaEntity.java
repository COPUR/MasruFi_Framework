package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.infrastructure.persistence.audit.ComplianceAuditEntityListener;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.data.domain.Persistable;

@Entity
@EntityListeners(ComplianceAuditEntityListener.class)
@Table(name = "msf_agent_mandates")
public class AgentMandateJpaEntity implements Persistable<String> {

    @Id
    @Column(name = "mandate_id", length = 64, nullable = false)
    private String mandateId;

    @Column(name = "agent_id", length = 64, nullable = false)
    private String agentId;

    @Column(name = "customer_id", length = 64, nullable = false)
    private String customerId;

    @Column(name = "scopes_json", length = 2000, nullable = false)
    private String scopesJson;

    @Column(name = "max_financing_minor", nullable = false)
    private long maxFinancingMinor;

    @Column(name = "daily_aggregate_cap_minor", nullable = false)
    private long dailyAggregateCapMinor;

    @Column(name = "consumed_daily_minor", nullable = false)
    private long consumedDailyMinor;

    @Column(name = "last_usage_date")
    private LocalDate lastUsageDate;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "allowed_asset_categories_json", length = 2000, nullable = false)
    private String allowedAssetCategoriesJson;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked", nullable = false)
    private boolean revoked;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Transient
    private boolean isNew;

    protected AgentMandateJpaEntity() {}

    public AgentMandateJpaEntity(
        String mandateId,
        String agentId,
        String customerId,
        String scopesJson,
        long maxFinancingMinor,
        long dailyAggregateCapMinor,
        long consumedDailyMinor,
        LocalDate lastUsageDate,
        String currency,
        String allowedAssetCategoriesJson,
        Instant expiresAt,
        boolean revoked,
        long version,
        boolean isNew
    ) {
        this.mandateId = mandateId;
        this.agentId = agentId;
        this.customerId = customerId;
        this.scopesJson = scopesJson;
        this.maxFinancingMinor = maxFinancingMinor;
        this.dailyAggregateCapMinor = dailyAggregateCapMinor;
        this.consumedDailyMinor = consumedDailyMinor;
        this.lastUsageDate = lastUsageDate;
        this.currency = currency;
        this.allowedAssetCategoriesJson = allowedAssetCategoriesJson;
        this.expiresAt = expiresAt;
        this.revoked = revoked;
        this.version = version;
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return mandateId;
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

    public String getMandateId() {
        return mandateId;
    }

    public String getAgentId() {
        return agentId;
    }

    public String getCustomerId() {
        return customerId;
    }

    public String getScopesJson() {
        return scopesJson;
    }

    public long getMaxFinancingMinor() {
        return maxFinancingMinor;
    }

    public long getDailyAggregateCapMinor() {
        return dailyAggregateCapMinor;
    }

    public long getConsumedDailyMinor() {
        return consumedDailyMinor;
    }

    public LocalDate getLastUsageDate() {
        return lastUsageDate;
    }

    public String getCurrency() {
        return currency;
    }

    public String getAllowedAssetCategoriesJson() {
        return allowedAssetCategoriesJson;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public boolean isRevoked() {
        return revoked;
    }

    public long getVersion() {
        return version;
    }
}
