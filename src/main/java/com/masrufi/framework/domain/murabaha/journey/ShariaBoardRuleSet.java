package com.masrufi.framework.domain.murabaha.journey;

import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Externalized versioned Sharia Supervisory Board rule definition (no invented rulings).
 */
public record ShariaBoardRuleSet(
    String ruleVersion,
    String contractType,
    BoardApprovalStatus boardApprovalStatus,
    String approvedBy,
    Instant effectiveFrom,
    int maxMarkupBps,
    Set<String> allowedAssetCategories,
    Set<String> prohibitedKeywords,
    boolean requireSupplierOwnershipBeforeSale,
    boolean requireFixedNonCompoundingPrice,
    boolean requireHumanSignature
) {
    public enum BoardApprovalStatus {
        APPROVED,
        DRAFT,
        SUSPENDED,
        RETIRED
    }

    public ShariaScreeningResult evaluate(
        String assetCategory,
        String assetDescription,
        long costPriceMinor,
        long markupMinor,
        boolean supplierOwnershipVerified,
        boolean fixedNonCompoundingPrice,
        Instant evaluatedAt
    ) {
        if (boardApprovalStatus != BoardApprovalStatus.APPROVED) {
            throw new ShariaComplianceException(
                "Sharia rule version '" + ruleVersion + "' is not APPROVED (status=" + boardApprovalStatus + ")"
            );
        }
        if (evaluatedAt.isBefore(effectiveFrom)) {
            throw new ShariaComplianceException(
                "Sharia rule version '" + ruleVersion + "' is not yet effective"
            );
        }

        List<String> failures = new ArrayList<>();
        if (!allowedAssetCategories.contains(assetCategory)) {
            failures.add("Asset category '" + assetCategory + "' is not permitted under " + ruleVersion);
        }
        String upperDesc = assetDescription == null ? "" : assetDescription.toUpperCase(Locale.ROOT);
        for (String keyword : prohibitedKeywords) {
            if (upperDesc.contains(keyword.toUpperCase(Locale.ROOT))) {
                failures.add("Prohibited asset keyword detected: " + keyword);
            }
        }
        if (requireSupplierOwnershipBeforeSale && !supplierOwnershipVerified) {
            failures.add("Supplier ownership prior to sale must be verified");
        }
        if (requireFixedNonCompoundingPrice && !fixedNonCompoundingPrice) {
            failures.add("Murabaha price must be fixed and non-compounding");
        }
        BigInteger markupBps = BigInteger.valueOf(markupMinor)
            .multiply(BigInteger.valueOf(10_000L))
            .divide(BigInteger.valueOf(costPriceMinor));
        if (markupBps.compareTo(BigInteger.valueOf(maxMarkupBps)) > 0) {
            failures.add("Markup exceeds Sharia board maxMarkupBps=" + maxMarkupBps);
        }

        if (failures.isEmpty()) {
            return new ShariaScreeningResult(
                ruleVersion,
                true,
                List.of("Passed versioned Sharia board rule checks under " + ruleVersion),
                evaluatedAt
            );
        }
        return new ShariaScreeningResult(ruleVersion, false, List.copyOf(failures), evaluatedAt);
    }
}
