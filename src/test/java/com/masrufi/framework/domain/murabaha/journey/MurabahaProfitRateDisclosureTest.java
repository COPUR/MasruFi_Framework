package com.masrufi.framework.domain.murabaha.journey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureJpaEntity;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MurabahaProfitRateDisclosureTest {

    private static final ShariaBoardRuleSet APPROVED_RULE_SET = new ShariaBoardRuleSet(
        "SHARIA-2026-V1",
        "MURABAHA",
        ShariaBoardRuleSet.BoardApprovalStatus.APPROVED,
        "SHARIA-BOARD",
        Instant.parse("2025-01-01T00:00:00Z"),
        1500,
        Set.of("VEHICLE", "HOME"),
        Set.of("GAMBLING"),
        true,
        true,
        true
    );

    private static final ShariaBoardRuleCatalog RULE_CATALOG = version ->
        "SHARIA-2026-V1".equals(version) ? Optional.of(APPROVED_RULE_SET) : Optional.empty();

    private static MurabahaFinancingCase preparedCaseWithOwnership(long costMinor, long markupMinor) {
        MurabahaFinancingCase c = MurabahaFinancingCase.request(
            "CASE-MSF42-1",
            "MND-MSF42-1",
            "CUST-1",
            "VEHICLE",
            "Electric SUV",
            "SUP-1",
            costMinor,
            markupMinor,
            "AED",
            12,
            "SHARIA-2026-V1"
        );
        c.screen(RULE_CATALOG, true, true, Instant.parse("2026-01-01T08:00:00Z"));
        c.recordFinancierAssetOwnership(true, "ACQ-42", "OWN-EVIDENCE-42", Instant.parse("2026-01-01T09:00:00Z"));
        c.prepareContract("ACQ-42");
        return c;
    }

    @Test
    void recordsCostMarkupTotalPriceAndProfitRateImmutablyBeforeCustomerAcceptance() {
        MurabahaFinancingCase financingCase = preparedCaseWithOwnership(10_000_000L, 800_000L);
        Instant disclosedAt = Instant.parse("2026-01-01T09:30:00Z");

        MurabahaFinancingCase.ProfitRateDisclosure disclosure =
            financingCase.discloseProfitRate(RULE_CATALOG, true, disclosedAt);

        assertThat(disclosure.caseId()).isEqualTo("CASE-MSF42-1");
        assertThat(disclosure.costPriceMinor()).isEqualTo(10_000_000L);
        assertThat(disclosure.markupMinor()).isEqualTo(800_000L);
        assertThat(disclosure.totalSaleMinor()).isEqualTo(10_800_000L);
        assertThat(disclosure.profitRateBps()).isEqualTo(800L);
        assertThat(disclosure.assetOwnershipVerified()).isTrue();
        assertThat(disclosure.immutableBeforeAcceptance()).isTrue();
        assertThat(disclosure.disclosureDigest()).hasSize(64);
    }

    @Test
    void failsClosedWhenAssetOwnershipIsMissing() {
        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            "CASE-MSF42-NO-OWN",
            "MND-MSF42-1",
            "CUST-1",
            "VEHICLE",
            "Sedan",
            "SUP-1",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SHARIA-2026-V1"
        );
        financingCase.screen(RULE_CATALOG, true, true, Instant.parse("2026-01-01T08:00:00Z"));

        assertThatThrownBy(() ->
            financingCase.discloseProfitRate(RULE_CATALOG, true, Instant.parse("2026-01-01T09:30:00Z")))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("asset ownership");
    }

    @Test
    void failsClosedOnPostAcceptanceDisclosureOrMarkupMutation() {
        MurabahaFinancingCase signedCase = preparedCaseWithOwnership(10_000_000L, 800_000L);
        signedCase.recordHumanSignature("SIGNER-1", "SIG-42", true, Instant.parse("2026-01-01T10:00:00Z"));

        assertThatThrownBy(() ->
            signedCase.discloseProfitRate(RULE_CATALOG, true, Instant.parse("2026-01-01T10:05:00Z")))
            .isInstanceOf(MurabahaStateConflictException.class);
        assertThatThrownBy(() ->
            signedCase.amendMarkup(900_000L, Instant.parse("2026-01-01T10:06:00Z")))
            .isInstanceOf(MurabahaStateConflictException.class);
        assertThat(signedCase.getMarkupMinor()).isEqualTo(800_000L);
        assertThat(signedCase.getTotalSaleMinor()).isEqualTo(10_800_000L);
    }

    @Test
    void optimisticLockingVersionAnnotationPresentOnCaseAndProfitRateDisclosureEntities() {
        boolean caseHasVersion = Arrays.stream(MurabahaFinancingCaseJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class));
        boolean disclosureHasVersion = Arrays.stream(ProfitRateDisclosureJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class));

        assertThat(caseHasVersion).isTrue();
        assertThat(disclosureHasVersion).isTrue();
    }
}
