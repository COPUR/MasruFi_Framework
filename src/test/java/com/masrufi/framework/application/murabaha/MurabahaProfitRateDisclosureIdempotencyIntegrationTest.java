package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.audit.SecurityAuditLogRecord;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureSpringDataRepository;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

@SpringBootTest
class MurabahaProfitRateDisclosureIdempotencyIntegrationTest {

    private static final Instant MANDATE_EXPIRY = Instant.parse("2028-12-31T00:00:00Z");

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

    @Autowired
    private AuditService auditService;

    @Test
    void enforcesIdempotentReplayConflictDetectionBoundedScopeOptimisticLockingAndAsyncApi() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseIdA = "CASE-MSF71-A-" + suffix;
        String caseIdB = "CASE-MSF71-B-" + suffix;
        String mandateId = "MND-MSF71-" + suffix;
        // Deliberately > 48 chars so raw prefix+actorId would exceed VARCHAR(64) without bounded hashing
        String longCustomerId = "CUST-MSF71-INSTITUTIONAL-" + UUID.randomUUID();

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-71",
            longCustomerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));

        caseRepository.save(preparedCase(caseIdA, mandateId, longCustomerId));
        caseRepository.save(preparedCase(caseIdB, mandateId, longCustomerId));

        String sharedKey = "idem-msf71-" + suffix;
        MurabahaJourneyService.ProfitRateDisclosureResult first = journeyService.discloseProfitRate(
            sharedKey,
            UUID.randomUUID().toString(),
            null,
            longCustomerId,
            caseIdA
        );

        assertThat(first.costPriceMinor()).isEqualTo(10_000_000L);
        assertThat(first.markupMinor()).isEqualTo(800_000L);
        assertThat(first.totalSaleMinor()).isEqualTo(10_800_000L);
        assertThat(first.profitRateBps()).isEqualTo(800L);
        assertThat(first.assetOwnershipVerified()).isTrue();
        assertThat(first.immutableBeforeAcceptance()).isTrue();

        // 1. Exact idempotent replay returns cached disclosure with zero duplicate outbox events
        MurabahaJourneyService.ProfitRateDisclosureResult replay = journeyService.discloseProfitRate(
            sharedKey,
            UUID.randomUUID().toString(),
            null,
            longCustomerId,
            caseIdA
        );
        assertThat(replay.disclosureId()).isEqualTo(first.disclosureId());
        assertThat(replay.disclosureDigest()).isEqualTo(first.disclosureDigest());
        assertThat(replay.disclosedAt()).isEqualTo(first.disclosedAt());

        // 2. Reusing the same idempotency key for a different case fails closed with 409 conflict
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            sharedKey,
            UUID.randomUUID().toString(),
            null,
            longCustomerId,
            caseIdB
        )).isInstanceOf(IdempotencyConflictException.class);
        assertThat(disclosureRepository.findByCaseId(caseIdB)).isEmpty();

        // 3. Blank idempotency key or blank actor fails closed
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "   ",
            UUID.randomUUID().toString(),
            null,
            longCustomerId,
            caseIdA
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-blank-actor-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "   ",
            caseIdA
        )).isInstanceOf(IllegalArgumentException.class);

        // 4. Verify persisted ProfitRateDisclosureJpaEntity state (all getters exercised)
        ProfitRateDisclosureJpaEntity persisted = disclosureRepository.findByCaseId(caseIdA).orElseThrow();
        assertThat(persisted.getDisclosureId()).isEqualTo(first.disclosureId());
        assertThat(persisted.getCaseId()).isEqualTo(caseIdA);
        assertThat(persisted.getCostPriceMinor()).isEqualTo(10_000_000L);
        assertThat(persisted.getMarkupMinor()).isEqualTo(800_000L);
        assertThat(persisted.getTotalSaleMinor()).isEqualTo(10_800_000L);
        assertThat(persisted.getProfitRateBps()).isEqualTo(800L);
        assertThat(persisted.getCurrency()).isEqualTo("AED");
        assertThat(persisted.getShariaRuleVersion()).isEqualTo("SB-MUR-2026.1");
        assertThat(persisted.isAssetOwnershipVerified()).isTrue();
        assertThat(persisted.getDisclosureDigest()).isEqualTo(first.disclosureDigest());
        assertThat(persisted.getDisclosedAt()).isNotNull();
        assertThat(persisted.getVersion()).isEqualTo(0L);

        // 5. Reaffirmation under a new idempotency key by the authorized agent preserves disclosureId,
        // bumps @Version, and audits actorType=AGENT
        MurabahaJourneyService.ProfitRateDisclosureResult reaffirmed = journeyService.discloseProfitRate(
            "idem-msf71-reaffirm-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AGENT-71",
            caseIdA
        );
        assertThat(reaffirmed.disclosureId()).isEqualTo(first.disclosureId());
        ProfitRateDisclosureJpaEntity updated = disclosureRepository.findByCaseId(caseIdA).orElseThrow();
        assertThat(updated.getVersion()).isEqualTo(1L);

        // 6. Reject null reaffirmation timestamp and enforce live JPA @Version optimistic locking conflict
        assertThatThrownBy(() -> updated.recordReaffirmation(null))
            .isInstanceOf(IllegalArgumentException.class);
        ProfitRateDisclosureJpaEntity staleCopyA = disclosureRepository.findByCaseId(caseIdA).orElseThrow();
        ProfitRateDisclosureJpaEntity staleCopyB = disclosureRepository.findByCaseId(caseIdA).orElseThrow();
        staleCopyA.recordReaffirmation(Instant.now().plusSeconds(10));
        disclosureRepository.saveAndFlush(staleCopyA);
        staleCopyB.recordReaffirmation(Instant.now().plusSeconds(20));
        assertThatThrownBy(() -> disclosureRepository.saveAndFlush(staleCopyB))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // 7. Post-disclosure pricing mutation cannot silently diverge DB vs outbox
        journeyService.amendMarkup(
            "idem-msf71-amend-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AGENT-71",
            caseIdA,
            mandateId,
            900_000L
        );
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-msf71-conflict-terms-" + suffix,
            UUID.randomUUID().toString(),
            null,
            longCustomerId,
            caseIdA
        ))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("immutable");
        assertThat(disclosureRepository.findByCaseId(caseIdA).orElseThrow().getMarkupMinor()).isEqualTo(800_000L);

        // 8. Verify exact outbox event count (2 total: initial + reaffirmation; 0 from replay) & AsyncAPI 3.0 conformance
        List<OutboxEventJpaEntity> disclosureEvents = outboxRepository.findAll().stream()
            .filter(e -> caseIdA.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .toList();
        assertThat(disclosureEvents).hasSize(2);
        assertThat(disclosureEvents.get(0).getPayloadJson()).contains(first.disclosureId()).contains("10800000");
        assertThat(disclosureEvents.get(1).getPayloadJson()).contains(first.disclosureId());

        List<OutboxEventJpaEntity> auditEvents = outboxRepository.findAll().stream()
            .filter(e -> caseIdA.equals(e.getPartitionKey())
                && "evt.msf.murabaha.audit.v1".equals(e.getCeType())
                && e.getPayloadJson().contains("DISCLOSE_PROFIT_RATE"))
            .toList();
        assertThat(auditEvents).hasSize(2);
        assertThat(auditEvents.stream().anyMatch(e -> e.getPayloadJson().contains("\"actorType\":\"CUSTOMER\""))).isTrue();
        assertThat(auditEvents.stream().anyMatch(e -> e.getPayloadJson().contains("\"actorType\":\"AGENT\""))).isTrue();

        List<OutboxEventJpaEntity> allContractEvents = new ArrayList<>(disclosureEvents);
        allContractEvents.addAll(auditEvents);
        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator();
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
    void rejectsMissingAssetOwnershipPostAcceptanceAndUnauthorizedCallerWithZeroStateCorruption() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String missingOwnCaseId = "CASE-MSF71-NOOWN-" + suffix;
        String signedCaseId = "CASE-MSF71-SIGNED-" + suffix;
        String mandateId = "MND-MSF71-FAIL-" + suffix;
        String customerId = "CUST-MSF71-FAIL-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-71",
            customerId,
            Set.of("msf:murabaha:request"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));

        MurabahaFinancingCase missingOwnership = MurabahaFinancingCase.rehydrate(
            missingOwnCaseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Sedan",
            "SUP-71",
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
        caseRepository.save(missingOwnership);

        MurabahaFinancingCase signed = preparedCase(signedCaseId, mandateId, customerId);
        signed.recordHumanSignature("SIGNER-71", "SIG-71", true, Instant.parse("2026-01-01T10:00:00Z"));
        caseRepository.save(signed);

        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-unauth-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "INTRUDER-71",
            missingOwnCaseId
        )).isInstanceOf(MandateViolationException.class);

        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-noown-" + suffix,
            UUID.randomUUID().toString(),
            null,
            customerId,
            missingOwnCaseId
        )).isInstanceOf(MurabahaStateConflictException.class);

        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-signed-" + suffix,
            UUID.randomUUID().toString(),
            null,
            customerId,
            signedCaseId
        )).isInstanceOf(MurabahaStateConflictException.class);

        assertThat(disclosureRepository.findByCaseId(missingOwnCaseId)).isEmpty();
        assertThat(disclosureRepository.findByCaseId(signedCaseId)).isEmpty();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> (missingOwnCaseId.equals(e.getPartitionKey()) || signedCaseId.equals(e.getPartitionKey()))
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isZero();

        // ShariaComplianceException path (over-cap markup) also persists durable REQUIRES_NEW DENIED audit record
        String overCapCaseId = "CASE-MSF71-OVERCAP-" + suffix;
        MurabahaFinancingCase overCapCase = preparedCase(overCapCaseId, mandateId, customerId);
        overCapCase.amendMarkup(5_000_000L, Instant.parse("2026-01-01T09:30:00Z"));
        caseRepository.save(overCapCase);
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-overcap-" + suffix,
            UUID.randomUUID().toString(),
            null,
            customerId,
            overCapCaseId
        )).isInstanceOf(ShariaComplianceException.class);
        assertThat(disclosureRepository.findByCaseId(overCapCaseId)).isEmpty();

        // Verify durable REQUIRES_NEW DENIED audit trails survived business transaction rollback
        List<SecurityAuditLogRecord> missingOwnAudit = auditService.findAuditTrailForEntity(missingOwnCaseId);
        assertThat(missingOwnAudit).anyMatch(r ->
            "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && r.metadataJson().contains("asset_ownership_required")
        );
        List<SecurityAuditLogRecord> overCapAudit = auditService.findAuditTrailForEntity(overCapCaseId);
        assertThat(overCapAudit).anyMatch(r ->
            "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && r.metadataJson().contains("sharia_compliance_rejected")
        );
        assertThat(auditService.findAuditTrailForEntity("   ")).isEmpty();
        assertThat(auditService.findAuditTrailForEntity(null)).isEmpty();
    }

    private MurabahaFinancingCase preparedCase(String caseId, String mandateId, String customerId) {
        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Electric SUV",
            "SUP-71",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-01-01T08:00:00Z"));
        financingCase.recordFinancierAssetOwnership(true, "ACQ-71", "OWN-71", Instant.parse("2026-01-01T09:00:00Z"));
        financingCase.prepareContract("ACQ-71");
        return financingCase;
    }
}
