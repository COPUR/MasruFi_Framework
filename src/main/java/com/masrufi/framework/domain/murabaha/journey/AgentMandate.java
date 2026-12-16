package com.masrufi.framework.domain.murabaha.journey;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
    private LocalDate lastUsageDate;
    private volatile boolean revoked;
    private long version;
    private boolean newEntity = true;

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

    public static AgentMandate rehydrate(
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
        AgentMandate mandate = new AgentMandate(
            mandateId,
            agentId,
            customerId,
            scopes,
            maxFinancingMinor,
            dailyAggregateCapMinor,
            currency,
            allowedAssetCategories,
            expiresAt
        );
        if (consumedDailyMinor < 0) {
            throw new IllegalArgumentException("consumedDailyMinor must be non-negative");
        }
        mandate.consumedDailyMinor = consumedDailyMinor;
        mandate.lastUsageDate = lastUsageDate;
        mandate.revoked = revoked;
        mandate.version = version;
        mandate.newEntity = false;
        return mandate;
    }

    public synchronized void authorize(
        String requiredScope,
        String requestCustomerId,
        String assetCategory,
        long amountMinor,
        String requestCurrency,
        Instant now
    ) {
        validateAuthorization(requiredScope, requestCustomerId, assetCategory, amountMinor, requestCurrency, now);
    }

    public synchronized void authorizeAndRecordUsage(
        String requiredScope,
        String requestCustomerId,
        String assetCategory,
        long amountMinor,
        String requestCurrency,
        Instant now
    ) {
        validateAuthorization(requiredScope, requestCustomerId, assetCategory, amountMinor, requestCurrency, now);
        recordUsageInternal(amountMinor, now);
    }

    /**
     * Authorizes an incremental financing increase: checks full {@code newTotalSaleMinor} against per-transaction cap
     * while charging only {@code deltaMinor} against the remaining daily aggregate cap.
     */
    public synchronized void authorizeAndRecordIncrease(
        String requiredScope,
        String requestCustomerId,
        String assetCategory,
        long newTotalSaleMinor,
        long deltaMinor,
        String requestCurrency,
        Instant now
    ) {
        validateMandateInvariants(requiredScope, requestCustomerId, assetCategory, requestCurrency, now);
        if (newTotalSaleMinor < 0 || deltaMinor < 0) {
            throw new IllegalArgumentException("Increase amounts must be non-negative");
        }
        if (newTotalSaleMinor > maxFinancingMinor) {
            throw new MandateCapExceededException("Requested amount exceeds mandate per-transaction cap");
        }
        long effectiveConsumed = effectiveConsumedForDate(now.atZone(ZoneOffset.UTC).toLocalDate());
        if (deltaMinor > dailyAggregateCapMinor - effectiveConsumed) {
            throw new MandateViolationException("Requested amount exceeds mandate daily aggregate cap");
        }
        recordUsageInternal(deltaMinor, now);
    }

    private void validateAuthorization(
        String requiredScope,
        String requestCustomerId,
        String assetCategory,
        long amountMinor,
        String requestCurrency,
        Instant now
    ) {
        validateMandateInvariants(requiredScope, requestCustomerId, assetCategory, requestCurrency, now);
        if (amountMinor < 0) {
            throw new IllegalArgumentException("amountMinor must be non-negative");
        }
        if (amountMinor > maxFinancingMinor) {
            throw new MandateCapExceededException("Requested amount exceeds mandate per-transaction cap");
        }
        long effectiveConsumed = effectiveConsumedForDate(now.atZone(ZoneOffset.UTC).toLocalDate());
        if (amountMinor > dailyAggregateCapMinor - effectiveConsumed) {
            throw new MandateViolationException("Requested amount exceeds mandate daily aggregate cap");
        }
    }

    private void validateMandateInvariants(
        String requiredScope,
        String requestCustomerId,
        String assetCategory,
        String requestCurrency,
        Instant now
    ) {
        Objects.requireNonNull(now, "now must not be null");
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
    }

    public synchronized void recordUsage(long amountMinor) {
        if (amountMinor < 0) {
            throw new IllegalArgumentException("amountMinor must be non-negative");
        }
        this.consumedDailyMinor = Math.addExact(this.consumedDailyMinor, amountMinor);
    }

    public synchronized void recordUsage(long amountMinor, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (amountMinor < 0) {
            throw new IllegalArgumentException("amountMinor must be non-negative");
        }
        recordUsageInternal(amountMinor, now);
    }

    private void recordUsageInternal(long amountMinor, Instant now) {
        LocalDate todayUtc = now.atZone(ZoneOffset.UTC).toLocalDate();
        if (lastUsageDate != null && !todayUtc.equals(lastUsageDate)) {
            this.consumedDailyMinor = 0L;
        }
        this.lastUsageDate = todayUtc;
        this.consumedDailyMinor = Math.addExact(this.consumedDailyMinor, amountMinor);
    }

    private long effectiveConsumedForDate(LocalDate todayUtc) {
        if (lastUsageDate != null && !todayUtc.equals(lastUsageDate)) {
            return 0L;
        }
        return consumedDailyMinor;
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

    public synchronized LocalDate getLastUsageDate() {
        return lastUsageDate;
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
