package com.masrufi.framework.domain.murabaha.journey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureJpaEntity;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MurabahaProfitRateDisclosureTest {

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

    private static MurabahaFinancingCase preparedCaseWithOwnership(long costMinor, long markupMinor) {
        MurabahaFinancingCase c = MurabahaFinancingCase.request(
            "CASE-MSF52-1",
            "MND-MSF52-1",
            "CUST-52",
            "VEHICLE",
            "Electric SUV",
            "SUP-52",
            costMinor,
            markupMinor,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        c.screen(RULE_CATALOG, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        c.recordFinancierAssetOwnership(true, "ACQ-52", "OWN-EVIDENCE-52", Instant.parse("2026-02-01T09:00:00Z"));
        c.prepareContract("ACQ-52");
        return c;
    }

    @Test
    void recordsCostMarkupTotalPriceAndProfitRateImmutablyBeforeCustomerAcceptance() {
        MurabahaFinancingCase financingCase = preparedCaseWithOwnership(10_000_000L, 800_000L);
        Instant disclosedAt = Instant.parse("2026-02-01T09:30:00Z");

        MurabahaFinancingCase.ProfitRateDisclosure disclosure =
            financingCase.discloseProfitRate(RULE_CATALOG, true, disclosedAt);

        assertThat(disclosure.caseId()).isEqualTo("CASE-MSF52-1");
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
            "CASE-MSF52-NO-OWN",
            "MND-MSF52-1",
            "CUST-52",
            "VEHICLE",
            "Sedan",
            "SUP-52",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(RULE_CATALOG, true, true, Instant.parse("2026-02-01T08:00:00Z"));

        assertThatThrownBy(() ->
            financingCase.discloseProfitRate(RULE_CATALOG, true, Instant.parse("2026-02-01T09:30:00Z")))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("asset ownership");
    }

    @Test
    void failsClosedOnPostAcceptanceDisclosureOrMarkupMutation() {
        MurabahaFinancingCase signedCase = preparedCaseWithOwnership(10_000_000L, 800_000L);
        signedCase.recordHumanSignature("SIGNER-1", "SIG-52", true, Instant.parse("2026-02-01T10:00:00Z"));

        assertThatThrownBy(() ->
            signedCase.discloseProfitRate(RULE_CATALOG, true, Instant.parse("2026-02-01T10:05:00Z")))
            .isInstanceOf(MurabahaStateConflictException.class);
        assertThatThrownBy(() ->
            signedCase.amendMarkup(900_000L, Instant.parse("2026-02-01T10:06:00Z")))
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
