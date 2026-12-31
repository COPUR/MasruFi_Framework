package com.masrufi.framework.application.orchestration;

/**
 * Command payload for initiating and Sharia-screening a financial product orchestration.
 */
public record ShariaProductOrchestrationCommand(
    String contractType,
    String customerId,
    String mandateId,
    String assetCategory,
    String assetDescription,
    long principalMinor,
    long profitOrRentalMinor,
    String currency,
    String shariaRuleVersion,
    boolean supplierOwnershipVerified,
    boolean fixedNonCompoundingPrice
) {}
