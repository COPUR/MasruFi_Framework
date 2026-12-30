package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.acceptance.msf42.Msf42StandaloneSteps;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureSpringDataRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

@SpringBootTest
class MurabahaProfitRateDisclosureIntegrationTest {

    @Autowired
    private MurabahaJourneyService journeyService;

    @Autowired
    private AgentMandateRepositoryPort mandateRepository;

    @Autowired
    private MurabahaCaseRepositoryPort caseRepository;

    @Autowired
    private ShariaBoardRuleCatalog ruleCatalog;

    @Autowired
    private ProfitRateDisclosureSpringDataRepository disclosureRepository;

    @Autowired
    private OutboxEventSpringDataRepository outboxRepository;

    @Test
    void disclosesProfitRateAtomicallyEnforcesOptimisticLockingAndValidatesAsyncApi() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF42-" + suffix;
        String mandateId = "MND-MSF42-" + suffix;
        String customerId = "CUST-MSF42-" + suffix;

        Msf42StandaloneSteps.saveMandate(mandateRepository, mandateId, "AGENT-1", customerId);
        MurabahaFinancingCase financingCase = Msf42StandaloneSteps.createPreparedCaseWithOwnership(
            ruleCatalog,
            caseId,
            mandateId,
            customerId
        );
        caseRepository.save(financingCase);

        String idemKey1 = "idem-msf42-" + suffix;
        MurabahaJourneyService.ProfitRateDisclosureResult result = journeyService.discloseProfitRate(
            idemKey1,
            UUID.randomUUID().toString(),
            null,
            customerId,
            caseId
        );

        assertThat(result.costPriceMinor()).isEqualTo(10_000_000L);
        assertThat(result.markupMinor()).isEqualTo(800_000L);
        assertThat(result.totalSaleMinor()).isEqualTo(10_800_000L);
        assertThat(result.profitRateBps()).isEqualTo(800L);
        assertThat(result.assetOwnershipVerified()).isTrue();
        assertThat(result.immutableBeforeAcceptance()).isTrue();

        // Idempotent replay returns cached disclosure without emitting a duplicate outbox event
        MurabahaJourneyService.ProfitRateDisclosureResult replay = journeyService.discloseProfitRate(
            idemKey1,
            UUID.randomUUID().toString(),
            null,
            customerId,
            caseId
        );
        assertThat(replay.disclosureId()).isEqualTo(result.disclosureId());

        ProfitRateDisclosureJpaEntity persisted = disclosureRepository.findByCaseId(caseId).orElseThrow();
        assertThat(persisted.getDisclosureId()).isEqualTo(result.disclosureId());
        assertThat(persisted.getCaseId()).isEqualTo(caseId);
        assertThat(persisted.getCostPriceMinor()).isEqualTo(10_000_000L);
        assertThat(persisted.getMarkupMinor()).isEqualTo(800_000L);
        assertThat(persisted.getTotalSaleMinor()).isEqualTo(10_800_000L);
        assertThat(persisted.getProfitRateBps()).isEqualTo(800L);
        assertThat(persisted.getCurrency()).isEqualTo("AED");
        assertThat(persisted.getShariaRuleVersion()).isEqualTo("SB-MUR-2026.1");
        assertThat(persisted.isAssetOwnershipVerified()).isTrue();
        assertThat(persisted.getDisclosureDigest()).isEqualTo(result.disclosureDigest());
        assertThat(persisted.getDisclosedAt()).isNotNull();
        long initialVersion = persisted.getVersion();
        assertThat(initialVersion).isEqualTo(0L);

        // Reaffirmation under a new idempotency key by the authorized agent preserves persisted disclosureId,
        // bumps @Version, and audits actorType=AGENT
        MurabahaJourneyService.ProfitRateDisclosureResult reaffirmed = journeyService.discloseProfitRate(
            "idem-msf42-reaffirm-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AGENT-1",
            caseId
        );
        assertThat(reaffirmed.disclosureId()).isEqualTo(result.disclosureId());
        ProfitRateDisclosureJpaEntity updated = disclosureRepository.findByCaseId(caseId).orElseThrow();
        assertThat(updated.getVersion()).isEqualTo(initialVersion + 1L);

        // Reject null reaffirmation timestamp and enforce live JPA @Version optimistic locking conflict
        assertThatThrownBy(() -> updated.recordReaffirmation(null))
            .isInstanceOf(IllegalArgumentException.class);
        ProfitRateDisclosureJpaEntity staleCopyA = disclosureRepository.findByCaseId(caseId).orElseThrow();
        ProfitRateDisclosureJpaEntity staleCopyB = disclosureRepository.findByCaseId(caseId).orElseThrow();
        staleCopyA.recordReaffirmation(Instant.now().plusSeconds(10));
        disclosureRepository.saveAndFlush(staleCopyA);
        staleCopyB.recordReaffirmation(Instant.now().plusSeconds(20));
        assertThatThrownBy(() -> disclosureRepository.saveAndFlush(staleCopyB))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // Post-disclosure markup change cannot silently diverge persisted disclosure vs outbox
        journeyService.amendMarkup(
            "idem-msf42-amend-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AGENT-1",
            caseId,
            mandateId,
            900_000L
        );
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-msf42-conflict-" + suffix,
            UUID.randomUUID().toString(),
            null,
            customerId,
            caseId
        ))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("immutable");
        assertThat(disclosureRepository.findByCaseId(caseId).orElseThrow().getMarkupMinor()).isEqualTo(800_000L);

        // Validate all emitted disclosure and audit outbox events against AsyncAPI 3.0
        List<OutboxEventJpaEntity> disclosureEvents = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .toList();
        assertThat(disclosureEvents).hasSize(2);
        assertThat(disclosureEvents.get(0).getPayloadJson())
            .contains(result.disclosureId())
            .contains("10800000")
            .contains("800");
        assertThat(disclosureEvents.get(1).getPayloadJson()).contains(result.disclosureId());

        List<OutboxEventJpaEntity> auditEvents = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.audit.v1".equals(e.getCeType())
                && e.getPayloadJson().contains("DISCLOSE_PROFIT_RATE"))
            .toList();
        assertThat(auditEvents).hasSize(2);
        assertThat(auditEvents.stream().anyMatch(e -> e.getPayloadJson().contains("\"actorType\":\"CUSTOMER\""))).isTrue();
        assertThat(auditEvents.stream().anyMatch(e -> e.getPayloadJson().contains("\"actorType\":\"AGENT\""))).isTrue();

        Msf42StandaloneSteps.assertEventsConformToAsyncApi(disclosureEvents);
        Msf42StandaloneSteps.assertEventsConformToAsyncApi(auditEvents);
    }

    @Test
    void rejectsMissingAssetOwnershipAndUnauthorizedCallerWithZeroStateCorruption() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF42-FAIL-" + suffix;
        String mandateId = "MND-MSF42-FAIL-" + suffix;
        String customerId = "CUST-MSF42-FAIL-" + suffix;

        Msf42StandaloneSteps.saveMandate(mandateRepository, mandateId, "AGENT-1", customerId);
        MurabahaFinancingCase financingCase = Msf42StandaloneSteps.createMissingOwnershipCase(
            caseId,
            mandateId,
            customerId
        );
        caseRepository.save(financingCase);

        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-msf42-unauth-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "INTRUDER-1",
            caseId
        )).isInstanceOf(MandateViolationException.class);

        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-msf42-fail-" + suffix,
            UUID.randomUUID().toString(),
            null,
            customerId,
            caseId
        )).isInstanceOf(MurabahaStateConflictException.class);

        assertThat(disclosureRepository.findByCaseId(caseId)).isEmpty();
        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).isEmpty();
    }
}
