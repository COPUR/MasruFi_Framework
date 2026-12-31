package com.masrufi.framework.api.orchestration;

import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationView;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.util.List;

/**
 * Strictly typed request and response DTOs for MSF-41 Sharia-compliant financial product orchestration.
 */
public final class ShariaProductOrchestrationDtos {

    private ShariaProductOrchestrationDtos() {}

    public record InitiateOrchestrationRequest(
        @NotBlank String contractType,
        @NotBlank String customerId,
        @NotBlank String mandateId,
        @NotBlank String assetCategory,
        @NotBlank String assetDescription,
        @Positive long principalMinor,
        @Min(0) long profitOrRentalMinor,
        @NotBlank @Pattern(regexp = "^[A-Z]{3}$") String currency,
        @NotBlank String shariaRuleVersion,
        boolean supplierOwnershipVerified,
        boolean fixedNonCompoundingPrice
    ) {}

    public record ReverseOrchestrationRequest(
        @NotBlank String reason
    ) {}

    public record CustomerOrchestrationsResponse(
        String customerId,
        int totalCount,
        List<ShariaProductOrchestrationView> orchestrations
    ) {}
}
