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
class MurabahaProfitRateDisclosureAuditTrailIntegrationTest {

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
    void recordsDurableAllowedAndDeniedAuditTrailsWithOptimisticLockingRbacAndAsyncApiConformance() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF73-" + suffix;
        String mandateId = "MND-MSF73-" + suffix;
        String customerId = "CUST-MSF73-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-73",
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
        caseRepository.save(preparedCase(caseId, mandateId, customerId));

        String idemKey1 = "idem-msf73-" + suffix;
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

        // Idempotent replay produces zero duplicate outbox or audit entries
        MurabahaJourneyService.ProfitRateDisclosureResult replay = journeyService.discloseProfitRate(
            idemKey1,
            UUID.randomUUID().toString(),
            null,
            customerId,
            caseId
        );
        assertThat(replay.disclosureId()).isEqualTo(result.disclosureId());

        // Exercise all getters on ProfitRateDisclosureJpaEntity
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
        assertThat(persisted.getVersion()).isEqualTo(0L);

        // Agent reaffirmation preserves disclosureId, bumps @Version, and audits actorType=AGENT
        MurabahaJourneyService.ProfitRateDisclosureResult reaffirmed = journeyService.discloseProfitRate(
            "idem-msf73-reaffirm-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AGENT-73",
            caseId
        );
        assertThat(reaffirmed.disclosureId()).isEqualTo(result.disclosureId());
        ProfitRateDisclosureJpaEntity updated = disclosureRepository.findByCaseId(caseId).orElseThrow();
        assertThat(updated.getVersion()).isEqualTo(1L);

        // Live JPA @Version optimistic locking conflict
        assertThatThrownBy(() -> updated.recordReaffirmation(null))
            .isInstanceOf(IllegalArgumentException.class);
        ProfitRateDisclosureJpaEntity staleA = disclosureRepository.findByCaseId(caseId).orElseThrow();
        ProfitRateDisclosureJpaEntity staleB = disclosureRepository.findByCaseId(caseId).orElseThrow();
        staleA.recordReaffirmation(Instant.now().plusSeconds(10));
        disclosureRepository.saveAndFlush(staleA);
        staleB.recordReaffirmation(Instant.now().plusSeconds(20));
        assertThatThrownBy(() -> disclosureRepository.saveAndFlush(staleB))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // Conflicting post-disclosure pricing mutation fails closed AND preserves a durable DENIED audit record
        journeyService.amendMarkup(
            "idem-msf73-amend-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AGENT-73",
            caseId,
            mandateId,
            900_000L
        );
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-msf73-conflict-" + suffix,
            UUID.randomUUID().toString(),
            null,
            customerId,
            caseId
        ))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("immutable");
        assertThat(disclosureRepository.findByCaseId(caseId).orElseThrow().getMarkupMinor()).isEqualTo(800_000L);

        // RBAC-guarded audit trail returns both ALLOWED (2) and durable DENIED (1) records
        List<SecurityAuditLogRecord> auditorTrail = journeyService.getProfitRateDisclosureAuditTrail(
            caseId,
            "sharia-auditor-73",
            true
        );
        assertThat(auditorTrail).hasSize(3);
        assertThat(auditorTrail.stream().filter(r -> AuditService.OUTCOME_ALLOWED.equals(r.outcome())).count())
            .isEqualTo(2L);
        assertThat(auditorTrail.stream().filter(r -> AuditService.OUTCOME_DENIED.equals(r.outcome())).count())
            .isEqualTo(1L);
        assertThat(auditorTrail.stream()
            .filter(r -> AuditService.OUTCOME_DENIED.equals(r.outcome()))
            .findFirst()
            .orElseThrow()
            .metadataJson()).contains("profit_rate_disclosure_immutable");

        // Customer and owning agent can view trail; unauthorized actor is rejected fail-closed
        assertThat(journeyService.getProfitRateDisclosureAuditTrail(caseId, customerId, false)).hasSize(3);
        assertThat(journeyService.getProfitRateDisclosureAuditTrail(caseId, "AGENT-73", false)).hasSize(3);
        assertThatThrownBy(() -> journeyService.getProfitRateDisclosureAuditTrail(caseId, "INTRUDER-73", false))
            .isInstanceOf(MandateViolationException.class);
        assertThat(auditService.findAuditTrailForEntity(" ")).isEmpty();

        // Validate emitted disclosure & audit outbox events against AsyncAPI 3.0
        List<OutboxEventJpaEntity> disclosureEvents = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .toList();
        assertThat(disclosureEvents).hasSize(2);
        List<OutboxEventJpaEntity> auditEvents = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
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
    void preservesDurableDeniedAuditRecordsOnMissingOwnershipAndPostAcceptanceRejections() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String missingOwnCaseId = "CASE-MSF73-NOOWN-" + suffix;
        String signedCaseId = "CASE-MSF73-SIGNED-" + suffix;
        String mandateId = "MND-MSF73-FAIL-" + suffix;
        String customerId = "CUST-MSF73-FAIL-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-73",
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
            "SUP-73",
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
        signed.recordHumanSignature("SIGNER-73", "SIG-73", true, Instant.parse("2026-01-01T10:00:00Z"));
        caseRepository.save(signed);

        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-unauth-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "INTRUDER-73",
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

        // Zero business state corruption
        assertThat(disclosureRepository.findByCaseId(missingOwnCaseId)).isEmpty();
        assertThat(disclosureRepository.findByCaseId(signedCaseId)).isEmpty();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> (missingOwnCaseId.equals(e.getPartitionKey()) || signedCaseId.equals(e.getPartitionKey()))
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isZero();

        // Durable DENIED audit trail records survived rollback
        List<SecurityAuditLogRecord> noOwnAudit = journeyService.getProfitRateDisclosureAuditTrail(
            missingOwnCaseId, "sharia-auditor-73", true
        );
        assertThat(noOwnAudit).hasSize(1);
        assertThat(noOwnAudit.get(0).outcome()).isEqualTo(AuditService.OUTCOME_DENIED);
        assertThat(noOwnAudit.get(0).metadataJson()).contains("asset_ownership_required");

        List<SecurityAuditLogRecord> signedAudit = journeyService.getProfitRateDisclosureAuditTrail(
            signedCaseId, "sharia-auditor-73", true
        );
        assertThat(signedAudit).hasSize(1);
        assertThat(signedAudit.get(0).outcome()).isEqualTo(AuditService.OUTCOME_DENIED);
        assertThat(signedAudit.get(0).metadataJson()).contains("price_locked_after_signature");
    }

    @Test
    void recordsDurableDeniedAuditOnShariaRejectionEnforcesIdempotencyConflictAndBoundedScope() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String unapprovedRuleCaseId = "CASE-MSF74-SHARIA-" + suffix;
        String validCaseId = "CASE-MSF74-VALID-" + suffix;
        String secondCaseId = "CASE-MSF74-OTHER-" + suffix;
        String mandateId = "MND-MSF74-" + suffix;
        // 56 chars: fits customer_id VARCHAR(64) while "msf:profit-disc:" + customerId (72 chars) triggers hashed scope
        String longCustomerId = "CUST-MSF74-" + UUID.randomUUID() + "-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-74",
            longCustomerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));

        MurabahaFinancingCase unapprovedRuleCase = MurabahaFinancingCase.rehydrate(
            unapprovedRuleCaseId,
            mandateId,
            longCustomerId,
            "VEHICLE",
            "Sedan",
            "SUP-74",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-UNAPPROVED-DRAFT",
            MurabahaCaseStatus.SHARIA_APPROVED,
            List.of("Draft"),
            null,
            null,
            null,
            null,
            false,
            List.of(),
            0L
        );
        unapprovedRuleCase.recordFinancierAssetOwnership(
            true,
            "ACQ-74",
            "OWN-74",
            Instant.parse("2026-01-01T09:00:00Z")
        );
        unapprovedRuleCase.prepareContract("ACQ-74");
        caseRepository.save(unapprovedRuleCase);
        caseRepository.save(preparedCase(validCaseId, mandateId, longCustomerId));
        caseRepository.save(preparedCase(secondCaseId, mandateId, longCustomerId));

        // ShariaComplianceException rolls back business write but commits durable DENIED audit trail
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-sharia-deny-" + suffix,
            UUID.randomUUID().toString(),
            null,
            longCustomerId,
            unapprovedRuleCaseId
        )).isInstanceOf(ShariaComplianceException.class);
        assertThat(disclosureRepository.findByCaseId(unapprovedRuleCaseId)).isEmpty();
        List<SecurityAuditLogRecord> shariaAudit = journeyService.getProfitRateDisclosureAuditTrail(
            unapprovedRuleCaseId, "sharia-auditor-74", true
        );
        assertThat(shariaAudit).hasSize(1);
        assertThat(shariaAudit.get(0).outcome()).isEqualTo(AuditService.OUTCOME_DENIED);
        assertThat(shariaAudit.get(0).metadataJson()).contains("sharia_compliance_rejected");

        // Long actorId persists within VARCHAR(64) scope and rejects cross-case idempotency key reuse
        String sharedKey = "idem-shared-msf74-" + suffix;
        MurabahaJourneyService.ProfitRateDisclosureResult first = journeyService.discloseProfitRate(
            sharedKey,
            UUID.randomUUID().toString(),
            null,
            longCustomerId,
            validCaseId
        );
        assertThat(first.caseId()).isEqualTo(validCaseId);
        assertThat(MurabahaJourneyService.profitRateDisclosureIdempotencyScope(longCustomerId).length())
            .isLessThanOrEqualTo(64);

        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            sharedKey,
            UUID.randomUUID().toString(),
            null,
            longCustomerId,
            secondCaseId
        )).isInstanceOf(IdempotencyConflictException.class);
        assertThat(disclosureRepository.findByCaseId(secondCaseId)).isEmpty();
    }

    private MurabahaFinancingCase preparedCase(String caseId, String mandateId, String customerId) {
        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Electric SUV",
            "SUP-73",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-01-01T08:00:00Z"));
        financingCase.recordFinancierAssetOwnership(true, "ACQ-73", "OWN-73", Instant.parse("2026-01-01T09:00:00Z"));
        financingCase.prepareContract("ACQ-73");
        return financingCase;
    }
}
