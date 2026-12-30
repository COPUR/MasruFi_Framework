package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.infrastructure.persistence.murabaha.AssetOwnershipReceiptJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.AssetOwnershipReceiptSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class MurabahaAssetOwnershipVerificationIntegrationTest {

    @Autowired
    private MurabahaJourneyService journeyService;

    @Autowired
    private AgentMandateRepositoryPort mandateRepository;

    @Autowired
    private MurabahaCaseRepositoryPort caseRepository;

    @Autowired
    private ShariaBoardRuleCatalog ruleCatalog;

    @Autowired
    private AssetOwnershipReceiptSpringDataRepository receiptRepository;

    @Autowired
    private OutboxEventSpringDataRepository outboxRepository;

    @Test
    void verifiesOwnershipReceiptAtomicallyAndEmitsOutboxAndAuditEvents() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF43-" + suffix;
        String mandateId = "MND-MSF43-" + suffix;
        String customerId = "CUST-MSF43-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-43",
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
            "Electric Fleet Van",
            "SUP-MSF43",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        caseRepository.save(financingCase);

        MurabahaJourneyService.AssetOwnershipVerificationResult result =
            journeyService.verifyPreSaleAssetOwnership(
                "idem-msf43-" + suffix,
                UUID.randomUUID().toString(),
                null,
                "AGENT-43",
                caseId,
                "SUP-MSF43",
                "ACQ-MSF43-" + suffix,
                "RCPT-OWN-MSF43-" + suffix
            );

        assertThat(result.verified()).isTrue();
        assertThat(result.supplierRef()).isEqualTo("SUP-MSF43");
        assertThat(result.receiptDigest()).hasSize(64);

        AssetOwnershipReceiptJpaEntity persisted = receiptRepository.findByCaseId(caseId).orElseThrow();
        assertThat(persisted.getReceiptDigest()).isEqualTo(result.receiptDigest());
        assertThat(persisted.getVersion()).isGreaterThanOrEqualTo(0L);

        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getPayloadJson()).contains("RCPT-OWN-MSF43-" + suffix);
    }

    @Test
    void rejectsMissingOwnershipReceiptFailClosedWithZeroStateCorruption() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF43-FAIL-" + suffix;
        String mandateId = "MND-MSF43-FAIL-" + suffix;
        String customerId = "CUST-MSF43-FAIL-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-43",
            customerId,
            Set.of("msf:murabaha:request"),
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
            "Sedan",
            "SUP-MSF43",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        caseRepository.save(financingCase);

        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-msf43-fail-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AGENT-43",
            caseId,
            "SUP-MSF43",
            "ACQ-MSF43-" + suffix,
            ""
        )).isInstanceOf(MurabahaStateConflictException.class);

        assertThat(receiptRepository.findByCaseId(caseId)).isEmpty();
        assertThat(caseRepository.findById(caseId).orElseThrow().isFinancierAssetOwned()).isFalse();
        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).isEmpty();
    }
}
