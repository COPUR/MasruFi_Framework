package com.masrufi.framework.domain.murabaha.journey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.infrastructure.persistence.murabaha.AssetOwnershipReceiptJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MurabahaAssetOwnershipVerificationGateTest {

    private static final ShariaBoardRuleSet APPROVED_RULE_SET = new ShariaBoardRuleSet(
        "SB-MUR-2026.1",
        "MURABAHA",
        ShariaBoardRuleSet.BoardApprovalStatus.APPROVED,
        "MasruFi-Sharia-Supervisory-Board",
        Instant.parse("2026-01-01T00:00:00Z"),
        2500,
        Set.of("VEHICLE", "EQUIPMENT"),
        Set.of("GAMBLING"),
        true,
        true,
        true
    );

    private static final ShariaBoardRuleCatalog RULE_CATALOG = version ->
        "SB-MUR-2026.1".equals(version) ? Optional.of(APPROVED_RULE_SET) : Optional.empty();

    private static MurabahaFinancingCase shariaApprovedCase() {
        MurabahaFinancingCase c = MurabahaFinancingCase.request(
            "CASE-MSF53-1",
            "MND-MSF53-1",
            "CUST-53",
            "VEHICLE",
            "Electric Fleet Van",
            "SUP-MSF53",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        c.screen(RULE_CATALOG, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        return c;
    }

    @Test
    void verifiesPreSaleAssetOwnershipReceiptAndAllowsContractPreparation() {
        MurabahaFinancingCase financingCase = shariaApprovedCase();
        Instant verifiedAt = Instant.parse("2026-02-01T09:00:00Z");

        MurabahaFinancingCase.AssetOwnershipVerificationReceipt receipt =
            financingCase.verifyPreSaleAssetOwnership(
                RULE_CATALOG,
                "SUP-MSF53",
                "ACQ-MSF53-01",
                "RCPT-OWN-MSF53-01",
                verifiedAt
            );

        assertThat(receipt.caseId()).isEqualTo("CASE-MSF53-1");
        assertThat(receipt.supplierRef()).isEqualTo("SUP-MSF53");
        assertThat(receipt.acquisitionRef()).isEqualTo("ACQ-MSF53-01");
        assertThat(receipt.ownershipEvidenceRef()).isEqualTo("RCPT-OWN-MSF53-01");
        assertThat(receipt.verified()).isTrue();
        assertThat(receipt.receiptDigest()).hasSize(64);
        assertThat(financingCase.isFinancierAssetOwned()).isTrue();

        financingCase.assertVerifiedOwnershipReceiptForSale();
        financingCase.prepareContract("ACQ-MSF53-01", true, true, verifiedAt);
        assertThat(financingCase.getStatus()).isEqualTo(MurabahaCaseStatus.PENDING_HUMAN_SIGNATURE);
    }

    @Test
    void rejectsSaleAndVerificationFailClosedWhenOwnershipReceiptMissingOrSupplierMismatched() {
        MurabahaFinancingCase financingCase = shariaApprovedCase();
        Instant verifiedAt = Instant.parse("2026-02-01T09:00:00Z");

        assertThatThrownBy(financingCase::assertVerifiedOwnershipReceiptForSale)
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("ownership receipt");

        assertThatThrownBy(() -> financingCase.verifyPreSaleAssetOwnership(
            RULE_CATALOG,
            "WRONG-SUPPLIER",
            "ACQ-MSF53-01",
            "RCPT-OWN-MSF53-01",
            verifiedAt
        )).isInstanceOf(MurabahaStateConflictException.class);

        assertThatThrownBy(() -> financingCase.verifyPreSaleAssetOwnership(
            RULE_CATALOG,
            "SUP-MSF53",
            "ACQ-MSF53-01",
            "   ",
            verifiedAt
        )).isInstanceOf(MurabahaStateConflictException.class);

        assertThat(financingCase.isFinancierAssetOwned()).isFalse();
        assertThat(financingCase.getStatus()).isEqualTo(MurabahaCaseStatus.SHARIA_APPROVED);
    }

    @Test
    void optimisticLockingVersionAnnotationPresentOnCaseAndAssetOwnershipReceiptEntities() {
        boolean caseHasVersion = Arrays.stream(MurabahaFinancingCaseJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class));
        boolean receiptHasVersion = Arrays.stream(AssetOwnershipReceiptJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class));

        assertThat(caseHasVersion).isTrue();
        assertThat(receiptHasVersion).isTrue();
    }
}
