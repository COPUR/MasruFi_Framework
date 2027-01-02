package com.masrufi.framework.domain.murabaha.journey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureJpaEntity;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MurabahaProfitRateDisclosureIdempotencyTest {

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
            "CASE-MSF71-1",
            "MND-MSF71-1",
            "CUST-71",
            "VEHICLE",
            "Electric SUV",
            "SUP-71",
            costMinor,
            markupMinor,
            "AED",
            12,
            "SHARIA-2026-V1"
        );
        c.screen(RULE_CATALOG, true, true, Instant.parse("2026-01-01T08:00:00Z"));
        c.recordFinancierAssetOwnership(true, "ACQ-71", "OWN-EVIDENCE-71", Instant.parse("2026-01-01T09:00:00Z"));
        c.prepareContract("ACQ-71");
        return c;
    }

    @Test
    void recordsCostMarkupTotalPriceAndProfitRateImmutablyBeforeCustomerAcceptance() {
        MurabahaFinancingCase financingCase = preparedCaseWithOwnership(10_000_000L, 800_000L);
        Instant disclosedAt = Instant.parse("2026-01-01T09:30:00Z");

        MurabahaFinancingCase.ProfitRateDisclosure disclosure =
            financingCase.discloseProfitRate(RULE_CATALOG, true, disclosedAt);

        assertThat(disclosure.caseId()).isEqualTo("CASE-MSF71-1");
        assertThat(disclosure.costPriceMinor()).isEqualTo(10_000_000L);
        assertThat(disclosure.markupMinor()).isEqualTo(800_000L);
        assertThat(disclosure.totalSaleMinor()).isEqualTo(10_800_000L);
        assertThat(disclosure.profitRateBps()).isEqualTo(800L);
        assertThat(disclosure.currency()).isEqualTo("AED");
        assertThat(disclosure.shariaRuleVersion()).isEqualTo("SHARIA-2026-V1");
        assertThat(disclosure.assetOwnershipVerified()).isTrue();
        assertThat(disclosure.immutableBeforeAcceptance()).isTrue();
        assertThat(disclosure.disclosureDigest()).hasSize(64);
        assertThat(disclosure.disclosedAt()).isEqualTo(disclosedAt);
    }

    @Test
    void failsClosedWhenAssetOwnershipMissingOrUnscreened() {
        MurabahaFinancingCase unscreened = MurabahaFinancingCase.request(
            "CASE-MSF71-UNSCREENED",
            "MND-MSF71-1",
            "CUST-71",
            "VEHICLE",
            "Sedan",
            "SUP-71",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SHARIA-2026-V1"
        );
        assertThatThrownBy(() ->
            unscreened.discloseProfitRate(RULE_CATALOG, false, Instant.parse("2026-01-01T09:30:00Z")))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("Sharia screening must be APPROVED");

        unscreened.screen(RULE_CATALOG, true, true, Instant.parse("2026-01-01T08:00:00Z"));
        assertThatThrownBy(() ->
            unscreened.discloseProfitRate(RULE_CATALOG, true, Instant.parse("2026-01-01T09:30:00Z")))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("asset ownership");
    }

    @Test
    void failsClosedOnPostAcceptanceDisclosureOrMarkupMutation() {
        MurabahaFinancingCase signedCase = preparedCaseWithOwnership(10_000_000L, 800_000L);
        signedCase.recordHumanSignature("SIGNER-71", "SIG-71", true, Instant.parse("2026-01-01T10:00:00Z"));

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
    void failsClosedOnShariaRuleViolationsAndOneMinorUnitCapBreach() {
        MurabahaFinancingCase preparedCase = preparedCaseWithOwnership(10_000_000L, 800_000L);
        Instant disclosedAt = Instant.parse("2026-01-01T09:30:00Z");

        assertThatThrownBy(() -> preparedCase.discloseProfitRate(v -> Optional.empty(), true, disclosedAt))
            .isInstanceOf(ShariaComplianceException.class)
            .hasMessageContaining("Unknown Sharia board rule version");

        ShariaBoardRuleSet draftRule = new ShariaBoardRuleSet(
            "SHARIA-2026-V1", "MURABAHA", ShariaBoardRuleSet.BoardApprovalStatus.DRAFT,
            "SHARIA-BOARD", Instant.parse("2025-01-01T00:00:00Z"), 1500,
            Set.of("VEHICLE"), Set.of("GAMBLING"), true, true, true
        );
        assertThatThrownBy(() -> preparedCase.discloseProfitRate(v -> Optional.of(draftRule), true, disclosedAt))
            .isInstanceOf(ShariaComplianceException.class)
            .hasMessageContaining("not APPROVED");

        ShariaBoardRuleSet futureRule = new ShariaBoardRuleSet(
            "SHARIA-2026-V1", "MURABAHA", ShariaBoardRuleSet.BoardApprovalStatus.APPROVED,
            "SHARIA-BOARD", Instant.parse("2027-01-01T00:00:00Z"), 1500,
            Set.of("VEHICLE"), Set.of("GAMBLING"), true, true, true
        );
        assertThatThrownBy(() -> preparedCase.discloseProfitRate(v -> Optional.of(futureRule), true, disclosedAt))
            .isInstanceOf(ShariaComplianceException.class)
            .hasMessageContaining("not yet effective");

        ShariaBoardRuleSet floatingRule = new ShariaBoardRuleSet(
            "SHARIA-2026-V1", "MURABAHA", ShariaBoardRuleSet.BoardApprovalStatus.APPROVED,
            "SHARIA-BOARD", Instant.parse("2025-01-01T00:00:00Z"), 1500,
            Set.of("VEHICLE"), Set.of("GAMBLING"), true, false, true
        );
        assertThatThrownBy(() -> preparedCase.discloseProfitRate(v -> Optional.of(floatingRule), true, disclosedAt))
            .isInstanceOf(ShariaComplianceException.class)
            .hasMessageContaining("fixed non-compounding price");

        MurabahaFinancingCase overCapByOneFils = preparedCaseWithOwnership(10_000_000L, 1_500_000L);
        overCapByOneFils.amendMarkup(1_500_001L, Instant.parse("2026-01-01T09:15:00Z"));
        assertThatThrownBy(() -> overCapByOneFils.discloseProfitRate(RULE_CATALOG, true, disclosedAt))
            .isInstanceOf(ShariaComplianceException.class)
            .hasMessageContaining("exceeds Sharia board cap");
    }

    @Test
    void calculatesProfitRateWithoutOverflowAndBoundsIdempotencyScopeWithin64Chars() {
        long costMinor = 5_000_000_000_000_000L;
        long markupMinor = 400_000_000_000_000L;
        MurabahaFinancingCase institutionalCase = preparedCaseWithOwnership(costMinor, markupMinor);

        MurabahaFinancingCase.ProfitRateDisclosure disclosure =
            institutionalCase.discloseProfitRate(RULE_CATALOG, true, Instant.parse("2026-01-01T09:30:00Z"));
        assertThat(disclosure.profitRateBps()).isEqualTo(800L);

        String shortScope = MurabahaJourneyService.profitRateDisclosureIdempotencyScope("CUST-71");
        String longActor = "CUST-MSF71-INSTITUTIONAL-UUID-0123456789abcdef-0123456789abcdef";
        String longScope = MurabahaJourneyService.profitRateDisclosureIdempotencyScope(longActor);
        assertThat(shortScope.length()).isLessThanOrEqualTo(64);
        assertThat(longScope.length()).isLessThanOrEqualTo(64);
        assertThat(longScope).isEqualTo(MurabahaJourneyService.profitRateDisclosureIdempotencyScope(longActor));
        assertThat(longScope).isNotEqualTo(shortScope);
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
