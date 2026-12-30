package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.infrastructure.persistence.murabaha.AssetOwnershipReceiptJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.AssetOwnershipReceiptSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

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
    void verifiesOwnershipReceiptAtomicallyEnforcesOptimisticLockingAndValidatesAsyncApi() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF43-" + suffix;
        String mandateId = "MND-MSF43-" + suffix;
        String customerId = "CUST-MSF43-" + suffix;
        String acqRef = "ACQ-MSF43-" + suffix;
        String evidenceRef = "RCPT-OWN-MSF43-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-43",
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            Instant.parse("2028-12-31T00:00:00Z")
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

        String idemKey1 = "idem-msf43-" + suffix;
        MurabahaJourneyService.AssetOwnershipVerificationResult result =
            journeyService.verifyPreSaleAssetOwnership(
                idemKey1,
                UUID.randomUUID().toString(),
                null,
                "AGENT-43",
                caseId,
                "SUP-MSF43",
                acqRef,
                evidenceRef
            );

        assertThat(result.verified()).isTrue();
        assertThat(result.supplierRef()).isEqualTo("SUP-MSF43");
        assertThat(result.receiptDigest()).hasSize(64);

        // Idempotent replay returns cached result without emitting duplicate outbox event
        MurabahaJourneyService.AssetOwnershipVerificationResult replay =
            journeyService.verifyPreSaleAssetOwnership(
                idemKey1,
                UUID.randomUUID().toString(),
                null,
                "AGENT-43",
                caseId,
                "SUP-MSF43",
                acqRef,
                evidenceRef
            );
        assertThat(replay.receiptId()).isEqualTo(result.receiptId());

        AssetOwnershipReceiptJpaEntity persisted = receiptRepository.findByCaseId(caseId).orElseThrow();
        assertThat(persisted.getReceiptId()).isEqualTo(result.receiptId());
        assertThat(persisted.getCaseId()).isEqualTo(caseId);
        assertThat(persisted.getSupplierRef()).isEqualTo("SUP-MSF43");
        assertThat(persisted.getAcquisitionRef()).isEqualTo(acqRef);
        assertThat(persisted.getOwnershipEvidenceRef()).isEqualTo(evidenceRef);
        assertThat(persisted.isVerified()).isTrue();
        assertThat(persisted.getShariaRuleVersion()).isEqualTo("SB-MUR-2026.1");
        assertThat(persisted.getReceiptDigest()).isEqualTo(result.receiptDigest());
        assertThat(persisted.getVerifiedAt()).isNotNull();
        long initialVersion = persisted.getVersion();
        assertThat(initialVersion).isEqualTo(0L);

        // Matching reverification under a new idempotency key by customer preserves receiptId,
        // bumps @Version, and audits actorType=CUSTOMER
        MurabahaJourneyService.AssetOwnershipVerificationResult reverified =
            journeyService.verifyPreSaleAssetOwnership(
                "idem-msf43-reverify-" + suffix,
                UUID.randomUUID().toString(),
                null,
                customerId,
                caseId,
                "SUP-MSF43",
                acqRef,
                evidenceRef
            );
        assertThat(reverified.receiptId()).isEqualTo(result.receiptId());
        AssetOwnershipReceiptJpaEntity updated = receiptRepository.findByCaseId(caseId).orElseThrow();
        assertThat(updated.getVersion()).isEqualTo(initialVersion + 1L);

        // Reject invalid reverification arguments and enforce live JPA @Version optimistic locking conflict
        assertThatThrownBy(() -> updated.recordReverification(" ", Instant.now()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> updated.recordReverification(result.receiptDigest(), null))
            .isInstanceOf(IllegalArgumentException.class);
        AssetOwnershipReceiptJpaEntity staleCopyA = receiptRepository.findByCaseId(caseId).orElseThrow();
        AssetOwnershipReceiptJpaEntity staleCopyB = receiptRepository.findByCaseId(caseId).orElseThrow();
        staleCopyA.recordReverification(result.receiptDigest(), Instant.now().plusSeconds(10));
        receiptRepository.saveAndFlush(staleCopyA);
        staleCopyB.recordReverification(result.receiptDigest(), Instant.now().plusSeconds(20));
        assertThatThrownBy(() -> receiptRepository.saveAndFlush(staleCopyB))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // Conflicting evidence re-verification fails closed without overwriting persisted receipt
        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-msf43-conflict-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AGENT-43",
            caseId,
            "SUP-MSF43",
            acqRef,
            "DIFFERENT-EVIDENCE-" + suffix
        ))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("conflicting evidence");
        assertThat(receiptRepository.findByCaseId(caseId).orElseThrow().getOwnershipEvidenceRef())
            .isEqualTo(evidenceRef);

        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(2);
        assertThat(events.get(0).getPayloadJson()).contains(result.receiptId()).contains(evidenceRef);
        assertThat(events.get(1).getPayloadJson()).contains(result.receiptId());

        List<OutboxEventJpaEntity> auditEvents = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.audit.v1".equals(e.getCeType())
                && e.getPayloadJson().contains("VERIFY_PRE_SALE_ASSET_OWNERSHIP"))
            .toList();
        assertThat(auditEvents).hasSize(2);
        assertThat(auditEvents.stream().anyMatch(e -> e.getPayloadJson().contains("\"actorType\":\"AGENT\""))).isTrue();
        assertThat(auditEvents.stream().anyMatch(e -> e.getPayloadJson().contains("\"actorType\":\"CUSTOMER\""))).isTrue();

        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator();
        List<OutboxEventJpaEntity> allContractEvents = new java.util.ArrayList<>(events);
        allContractEvents.addAll(auditEvents);
        List<MurabahaContractCompatibilityValidator.EventEnvelope> envelopes = allContractEvents.stream()
            .map(e -> new MurabahaContractCompatibilityValidator.EventEnvelope(
                e.getTopic(),
                e.getCeId(),
                e.getCeType(),
                e.getCeSpecVersion(),
                e.getCeSource(),
                e.getCeTime().toString(),
                e.getTraceparent(),
                e.getMandateId(),
                e.getPayloadJson()
            ))
            .toList();
        assertThat(validator.validateAsyncApiEvents(
            Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml"),
            envelopes
        )).isEmpty();
    }

    @Test
    void rejectsMissingOwnershipReceiptAndUnauthorizedCallerFailClosedWithZeroStateCorruption() {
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
            Instant.parse("2028-12-31T00:00:00Z")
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
            "idem-msf43-unauth-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "INTRUDER-43",
            caseId,
            "SUP-MSF43",
            "ACQ-MSF43-" + suffix,
            "RCPT-MSF43-" + suffix
        )).isInstanceOf(MandateViolationException.class);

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
