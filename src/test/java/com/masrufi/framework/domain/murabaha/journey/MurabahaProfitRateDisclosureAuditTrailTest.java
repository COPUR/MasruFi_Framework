package com.masrufi.framework.domain.murabaha.journey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.audit.SecurityAuditLogRecord;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureJpaEntity;
import jakarta.persistence.Version;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MurabahaProfitRateDisclosureAuditTrailTest {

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
            "CASE-MSF73-1",
            "MND-MSF73-1",
            "CUST-73",
            "VEHICLE",
            "Electric SUV",
            "SUP-73",
            costMinor,
            markupMinor,
            "AED",
            12,
            "SHARIA-2026-V1"
        );
        c.screen(RULE_CATALOG, true, true, Instant.parse("2026-01-01T08:00:00Z"));
        c.recordFinancierAssetOwnership(true, "ACQ-73", "OWN-EVIDENCE-73", Instant.parse("2026-01-01T09:00:00Z"));
        c.prepareContract("ACQ-73");
        return c;
    }

    @Test
    void recordsCostMarkupTotalPriceAndProfitRateImmutablyBeforeCustomerAcceptance() {
        MurabahaFinancingCase financingCase = preparedCaseWithOwnership(10_000_000L, 800_000L);
        Instant disclosedAt = Instant.parse("2026-01-01T09:30:00Z");

        MurabahaFinancingCase.ProfitRateDisclosure disclosure =
            financingCase.discloseProfitRate(RULE_CATALOG, true, disclosedAt);

        assertThat(disclosure.caseId()).isEqualTo("CASE-MSF73-1");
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
    void failsClosedWhenUnscreenedMissingOwnershipOrPostAcceptance() {
        MurabahaFinancingCase unscreened = MurabahaFinancingCase.request(
            "CASE-MSF73-UNSCREENED",
            "MND-MSF73-1",
            "CUST-73",
            "VEHICLE",
            "Sedan",
            "SUP-73",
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

        MurabahaFinancingCase signed = preparedCaseWithOwnership(10_000_000L, 800_000L);
        signed.recordHumanSignature("SIGNER-73", "SIG-73", true, Instant.parse("2026-01-01T10:00:00Z"));
        assertThatThrownBy(() ->
            signed.discloseProfitRate(RULE_CATALOG, true, Instant.parse("2026-01-01T10:05:00Z")))
            .isInstanceOf(MurabahaStateConflictException.class);
        assertThatThrownBy(() ->
            signed.amendMarkup(900_000L, Instant.parse("2026-01-01T10:06:00Z")))
            .isInstanceOf(MurabahaStateConflictException.class);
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

        MurabahaFinancingCase overCap = preparedCaseWithOwnership(10_000_000L, 1_500_000L);
        overCap.amendMarkup(1_500_001L, Instant.parse("2026-01-01T09:15:00Z"));
        assertThatThrownBy(() -> overCap.discloseProfitRate(RULE_CATALOG, true, disclosedAt))
            .isInstanceOf(ShariaComplianceException.class)
            .hasMessageContaining("exceeds Sharia board cap");
    }

    @Test
    void recordsRedactedDeniedJourneyAuditTraceAndBoundsIdempotencyScope() {
        OutboxPublishPort noopOutbox = new OutboxPublishPort() {
            @Override
            public PublishConfirmation publish(MurabahaOutboxEvent event) {
                return new PublishConfirmation(event.ceId(), Instant.now());
            }

            @Override
            public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
                return List.of();
            }

            @Override
            public List<MurabahaOutboxEvent> findAll() {
                return List.of();
            }

            @Override
            public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
                return List.of();
            }
        };
        AuditService auditService = AuditService.inMemoryBacked(
            noopOutbox,
            new ObjectMapper(),
            Clock.fixed(Instant.parse("2026-12-05T10:00:00Z"), ZoneOffset.UTC)
        );
        SecurityAuditLogRecord denied = auditService.recordDeniedJourneyAuditTrace(
            "DISCLOSE_PROFIT_RATE",
            "CASE-MSF73-1",
            "CUST-73",
            "11111111-1111-4111-8111-111111111111",
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            "Rejected Bearer eyJhbGciOiJIUzI1NiJ9.secret.sig",
            Map.of("rejectionCode", "asset_ownership_required", "shariaRuleVersion", "SHARIA-2026-V1")
        );
        assertThat(denied.outcome()).isEqualTo(AuditService.OUTCOME_DENIED);
        assertThat(denied.detailSummary()).doesNotContain("eyJhbGciOiJIUzI1NiJ9");
        assertThat(denied.metadataJson()).contains("asset_ownership_required");

        String longActor = "CUST-MSF73-INSTITUTIONAL-UUID-0123456789abcdef-0123456789abcdef";
        assertThat(MurabahaJourneyService.profitRateDisclosureIdempotencyScope("CUST-73").length())
            .isLessThanOrEqualTo(64);
        assertThat(MurabahaJourneyService.profitRateDisclosureIdempotencyScope(longActor).length())
            .isLessThanOrEqualTo(64);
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
