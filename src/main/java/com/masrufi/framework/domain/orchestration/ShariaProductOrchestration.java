package com.masrufi.framework.domain.orchestration;

import com.masrufi.framework.application.contracts.IslamicContractType;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * BIAN Control Record aggregate governing Sharia-compliant financial product orchestration
 * across MasruFi's six Islamic financing contract archetypes.
 */
public class ShariaProductOrchestration {

    private final String orchestrationId;
    private final IslamicContractType contractType;
    private final String shariaStandard;
    private final String customerId;
    private final String mandateId;
    private final String assetCategory;
    private final String assetDescription;
    private final long principalMinor;
    private final long profitOrRentalMinor;
    private final long totalObligationMinor;
    private final String currency;
    private final String shariaRuleVersion;
    private ShariaProductOrchestrationStatus status;
    private List<String> complianceNotes;
    private final Instant createdAt;
    private Instant updatedAt;
    private Instant bookedAt;
    private Instant settledAt;
    private Instant reversedAt;
    private String reversalReason;
    private long version;
    private boolean newEntity;

    private ShariaProductOrchestration(
        String orchestrationId,
        IslamicContractType contractType,
        String shariaStandard,
        String customerId,
        String mandateId,
        String assetCategory,
        String assetDescription,
        long principalMinor,
        long profitOrRentalMinor,
        String currency,
        String shariaRuleVersion,
        ShariaProductOrchestrationStatus status,
        List<String> complianceNotes,
        Instant createdAt,
        Instant updatedAt,
        Instant bookedAt,
        Instant settledAt,
        Instant reversedAt,
        String reversalReason,
        long version,
        boolean newEntity
    ) {
        this.orchestrationId = requireNonBlank(orchestrationId, "orchestrationId");
        this.contractType = Objects.requireNonNull(contractType, "contractType must not be null");
        this.shariaStandard = requireNonBlank(shariaStandard, "shariaStandard");
        this.customerId = requireNonBlank(customerId, "customerId");
        this.mandateId = requireNonBlank(mandateId, "mandateId");
        this.assetCategory = requireNonBlank(assetCategory, "assetCategory").toUpperCase(Locale.ROOT);
        this.assetDescription = requireNonBlank(assetDescription, "assetDescription");
        if (principalMinor <= 0L) {
            throw new IllegalArgumentException("principalMinor must be positive");
        }
        if (profitOrRentalMinor < 0L) {
            throw new IllegalArgumentException("profitOrRentalMinor must be non-negative");
        }
        if (contractType == IslamicContractType.QARD_HASSAN && profitOrRentalMinor != 0L) {
            throw new ShariaComplianceException(
                "QARD_HASSAN benevolent loan must have zero profit or markup (AAOIFI SS-19)"
            );
        }
        this.principalMinor = principalMinor;
        this.profitOrRentalMinor = profitOrRentalMinor;
        this.totalObligationMinor = Math.addExact(principalMinor, profitOrRentalMinor);
        String normalizedCurrency = requireNonBlank(currency, "currency").toUpperCase(Locale.ROOT);
        if (normalizedCurrency.length() != 3) {
            throw new IllegalArgumentException("currency must be a 3-letter ISO 4217 code");
        }
        this.currency = normalizedCurrency;
        this.shariaRuleVersion = requireNonBlank(shariaRuleVersion, "shariaRuleVersion");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.complianceNotes = complianceNotes == null ? List.of() : List.copyOf(complianceNotes);
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        this.bookedAt = bookedAt;
        this.settledAt = settledAt;
        this.reversedAt = reversedAt;
        this.reversalReason = reversalReason;
        this.version = version;
        this.newEntity = newEntity;
    }

    public static ShariaProductOrchestration initiate(
        String orchestrationId,
        IslamicContractType contractType,
        String shariaStandard,
        String customerId,
        String mandateId,
        String assetCategory,
        String assetDescription,
        long principalMinor,
        long profitOrRentalMinor,
        String currency,
        String shariaRuleVersion,
        Instant createdAt
    ) {
        return new ShariaProductOrchestration(
            orchestrationId,
            contractType,
            shariaStandard,
            customerId,
            mandateId,
            assetCategory,
            assetDescription,
            principalMinor,
            profitOrRentalMinor,
            currency,
            shariaRuleVersion,
            ShariaProductOrchestrationStatus.INITIATED,
            List.of(),
            createdAt,
            createdAt,
            null,
            null,
            null,
            null,
            0L,
            true
        );
    }

    public static ShariaProductOrchestration rehydrate(
        String orchestrationId,
        IslamicContractType contractType,
        String shariaStandard,
        String customerId,
        String mandateId,
        String assetCategory,
        String assetDescription,
        long principalMinor,
        long profitOrRentalMinor,
        String currency,
        String shariaRuleVersion,
        ShariaProductOrchestrationStatus status,
        List<String> complianceNotes,
        Instant createdAt,
        Instant updatedAt,
        Instant bookedAt,
        Instant settledAt,
        Instant reversedAt,
        String reversalReason,
        long version
    ) {
        return new ShariaProductOrchestration(
            orchestrationId,
            contractType,
            shariaStandard,
            customerId,
            mandateId,
            assetCategory,
            assetDescription,
            principalMinor,
            profitOrRentalMinor,
            currency,
            shariaRuleVersion,
            status,
            complianceNotes,
            createdAt,
            updatedAt,
            bookedAt,
            settledAt,
            reversedAt,
            reversalReason,
            version,
            false
        );
    }

    public void markScreenedCompliant(List<String> notes, Instant at) {
        if (status != ShariaProductOrchestrationStatus.INITIATED) {
            throw new ShariaOrchestrationStateException(
                "Cannot mark SCREENED_COMPLIANT from state " + status
            );
        }
        this.status = ShariaProductOrchestrationStatus.SCREENED_COMPLIANT;
        this.complianceNotes = notes == null ? List.of() : List.copyOf(notes);
        this.updatedAt = Objects.requireNonNull(at, "at must not be null");
    }

    public void book(Instant at) {
        if (status != ShariaProductOrchestrationStatus.SCREENED_COMPLIANT) {
            throw new ShariaOrchestrationStateException(
                "Cannot transition to BOOKED from state " + status
            );
        }
        Instant timestamp = Objects.requireNonNull(at, "at must not be null");
        this.status = ShariaProductOrchestrationStatus.BOOKED;
        this.bookedAt = timestamp;
        this.updatedAt = timestamp;
    }

    public void settle(Instant at) {
        if (status != ShariaProductOrchestrationStatus.BOOKED) {
            throw new ShariaOrchestrationStateException(
                "Cannot transition to SETTLED from state " + status
            );
        }
        Instant timestamp = Objects.requireNonNull(at, "at must not be null");
        this.status = ShariaProductOrchestrationStatus.SETTLED;
        this.settledAt = timestamp;
        this.updatedAt = timestamp;
    }

    public void reverse(String reason, Instant at) {
        if (status != ShariaProductOrchestrationStatus.BOOKED
            && status != ShariaProductOrchestrationStatus.SETTLED) {
            throw new ShariaOrchestrationStateException(
                "Cannot transition to REVERSED from state " + status
            );
        }
        String validatedReason = requireNonBlank(reason, "reason");
        Instant timestamp = Objects.requireNonNull(at, "at must not be null");
        this.status = ShariaProductOrchestrationStatus.REVERSED;
        this.reversalReason = validatedReason;
        this.reversedAt = timestamp;
        this.updatedAt = timestamp;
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

    public List<String> getComplianceNotes() {
        return complianceNotes;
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

    public boolean isNewEntity() {
        return newEntity;
    }

    public void markPersisted(long persistedVersion) {
        this.version = persistedVersion;
        this.newEntity = false;
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }
}
