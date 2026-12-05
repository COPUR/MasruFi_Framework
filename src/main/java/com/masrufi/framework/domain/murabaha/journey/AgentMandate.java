package com.masrufi.framework.domain.murabaha.journey;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * Family-local delegated agent mandate enforcing scopes, caps, allow-list, expiry, and immediate revocation.
 */
public class AgentMandate {

    private final String mandateId;
    private final String agentId;
    private final String customerId;
    private final Set<String> scopes;
    private final long maxFinancingMinor;
    private final long dailyAggregateCapMinor;
    private final String currency;
    private final Set<String> allowedAssetCategories;
    private final Instant expiresAt;
    private long consumedDailyMinor;
    private volatile boolean revoked;

    public AgentMandate(
        String mandateId,
        String agentId,
        String customerId,
        Set<String> scopes,
        long maxFinancingMinor,
        long dailyAggregateCapMinor,
        String currency,
        Set<String> allowedAssetCategories,
        Instant expiresAt
    ) {
        this.mandateId = requireNonBlank(mandateId, "mandateId");
        this.agentId = requireNonBlank(agentId, "agentId");
        this.customerId = requireNonBlank(customerId, "customerId");
        this.scopes = Set.copyOf(Objects.requireNonNull(scopes, "scopes must not be null"));
        if (this.scopes.isEmpty()) {
            throw new IllegalArgumentException("scopes must not be empty");
        }
        if (maxFinancingMinor <= 0 || dailyAggregateCapMinor < maxFinancingMinor) {
            throw new IllegalArgumentException("Invalid mandate financing caps");
        }
        this.maxFinancingMinor = maxFinancingMinor;
        this.dailyAggregateCapMinor = dailyAggregateCapMinor;
        this.currency = requireNonBlank(currency, "currency");
        this.allowedAssetCategories = Set.copyOf(
            Objects.requireNonNull(allowedAssetCategories, "allowedAssetCategories must not be null")
        );
        if (this.allowedAssetCategories.isEmpty()) {
            throw new IllegalArgumentException("allowedAssetCategories must not be empty");
        }
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }

    public synchronized void authorize(
        String requiredScope,
        String requestCustomerId,
        String assetCategory,
        long amountMinor,
        String requestCurrency,
        Instant now
    ) {
        if (revoked) {
            throw new MandateViolationException("Mandate has been revoked: " + mandateId);
        }
        if (now.isAfter(expiresAt)) {
            throw new MandateViolationException("Mandate expired at " + expiresAt);
        }
        if (!scopes.contains(requiredScope)) {
            throw new MandateViolationException("Mandate lacks required scope: " + requiredScope);
        }
        if (!customerId.equals(requestCustomerId)) {
            throw new MandateViolationException("Mandate customer mismatch");
        }
        if (assetCategory != null && !allowedAssetCategories.contains(assetCategory)) {
            throw new MandateViolationException("Asset category not allowed by mandate: " + assetCategory);
        }
        if (requestCurrency != null && !currency.equals(requestCurrency)) {
            throw new MandateViolationException("Mandate currency mismatch: expected " + currency);
        }
        if (amountMinor > maxFinancingMinor) {
            throw new MandateCapExceededException("Requested amount exceeds mandate per-transaction cap");
        }
        if (consumedDailyMinor + amountMinor > dailyAggregateCapMinor) {
            throw new MandateCapExceededException("Requested amount exceeds mandate daily aggregate cap");
        }
    }

    public synchronized void recordUsage(long amountMinor) {
        if (amountMinor < 0) {
            throw new IllegalArgumentException("amountMinor must be non-negative");
        }
        this.consumedDailyMinor += amountMinor;
    }

    public void revoke() {
        this.revoked = true;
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

    public Set<String> getScopes() {
        return scopes;
    }

    public long getMaxFinancingMinor() {
        return maxFinancingMinor;
    }

    public long getDailyAggregateCapMinor() {
        return dailyAggregateCapMinor;
    }

    public synchronized long getConsumedDailyMinor() {
        return consumedDailyMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public Set<String> getAllowedAssetCategories() {
        return allowedAssetCategories;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public boolean isRevoked() {
        return revoked;
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
