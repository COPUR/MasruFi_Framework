package com.masrufi.framework.application.orchestration;

import com.masrufi.framework.application.contracts.IslamicContractType;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestration;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestrationStatus;
import java.time.Instant;
import java.util.List;

/**
 * Immutable read/idempotency-snapshot projection of a Sharia product orchestration Control Record.
 */
public record ShariaProductOrchestrationView(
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
    List<String> complianceNotes,
    Instant createdAt,
    Instant updatedAt,
    Instant bookedAt,
    Instant settledAt,
    Instant reversedAt,
    String reversalReason,
    long version
) {

    public static ShariaProductOrchestrationView from(ShariaProductOrchestration o) {
        return new ShariaProductOrchestrationView(
            o.getOrchestrationId(),
            o.getContractType(),
            o.getShariaStandard(),
            o.getCustomerId(),
            o.getMandateId(),
            o.getAssetCategory(),
            o.getAssetDescription(),
            o.getPrincipalMinor(),
            o.getProfitOrRentalMinor(),
            o.getTotalObligationMinor(),
            o.getCurrency(),
            o.getShariaRuleVersion(),
            o.getStatus(),
            o.getComplianceNotes(),
            o.getCreatedAt(),
            o.getUpdatedAt(),
            o.getBookedAt(),
            o.getSettledAt(),
            o.getReversedAt(),
            o.getReversalReason(),
            o.getVersion()
        );
    }
}
