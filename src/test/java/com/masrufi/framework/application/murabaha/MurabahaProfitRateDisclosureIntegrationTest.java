package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureSpringDataRepository;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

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
    void disclosesProfitRateAtomicallyAndEmitsOutboxEvent() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF44-" + suffix;
        String mandateId = "MND-MSF44-" + suffix;
        String customerId = "CUST-MSF44-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-44",
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            Instant.now().plusSeconds(3600)
        ));

        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Electric SUV",
            "SUP-44",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        financingCase.recordFinancierAssetOwnership(true, "ACQ-44", "OWN-44", Instant.parse("2026-02-01T09:00:00Z"));
        financingCase.prepareContract("ACQ-44");
        caseRepository.save(financingCase);

        MurabahaJourneyService.ProfitRateDisclosureResult result = journeyService.discloseProfitRate(
            "idem-msf44-" + suffix,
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

        ProfitRateDisclosureJpaEntity persisted = disclosureRepository.findByCaseId(caseId).orElseThrow();
        assertThat(persisted.getDisclosureDigest()).isEqualTo(result.disclosureDigest());
        assertThat(persisted.getVersion()).isGreaterThanOrEqualTo(0L);

        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getPayloadJson()).contains("10800000").contains("800");
    }

    @Test
    void rejectsMissingAssetOwnershipWithZeroStateCorruption() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF44-FAIL-" + suffix;
        String mandateId = "MND-MSF44-FAIL-" + suffix;
        String customerId = "CUST-MSF44-FAIL-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-44",
            customerId,
            Set.of("msf:murabaha:request"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            Instant.now().plusSeconds(3600)
        ));

        MurabahaFinancingCase financingCase = MurabahaFinancingCase.rehydrate(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Sedan",
            "SUP-44",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1",
            MurabahaCaseStatus.SHARIA_APPROVED,
            List.of("Approved"),
            null,
            null,
            null,
            null,
            false,
            List.of(),
            0L
        );
        caseRepository.save(financingCase);

        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-msf44-fail-" + suffix,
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
