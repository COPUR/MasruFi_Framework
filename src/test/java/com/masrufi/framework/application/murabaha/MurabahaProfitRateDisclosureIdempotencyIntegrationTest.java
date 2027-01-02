package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.audit.SecurityAuditLogRecord;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitchEngagedException;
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

@SpringBootTest(properties = "masrufi.kill-switch.enabled=true")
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

    @Autowired
    private AgentKillSwitchService killSwitchService;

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

    @Test
    void rejectsRevokedAndExpiredAgentMandatesWithDurableDeniedAuditAndNormalizesActorAndCaseIds() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String revokedMandateId = "MND-MSF78-REV-" + suffix;
        String expiredMandateId = "MND-MSF78-EXP-" + suffix;
        String normMandateId = "MND-MSF78-NORM-" + suffix;
        String revokedCaseId = "CASE-MSF78-REV-" + suffix;
        String expiredCaseId = "CASE-MSF78-EXP-" + suffix;
        String normCaseId = "CASE-MSF78-NORM-" + suffix;
        String revokedAgentId = "AGENT-78-REV-" + suffix;
        String expiredAgentId = "AGENT-78-EXP-" + suffix;
        String normAgentId = "AGENT-78-NORM-" + suffix;
        String customerId = "CUST-MSF78-" + suffix;

        AgentMandate revokedMandate = new AgentMandate(
            revokedMandateId,
            revokedAgentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        );
        revokedMandate.revoke();
        mandateRepository.save(revokedMandate);
        caseRepository.save(preparedCase(revokedCaseId, revokedMandateId, customerId));

        // 1. Revoked delegated agent fails closed with MandateViolationException and durable REQUIRES_NEW DENIED audit
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-revoked-agent-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "  " + revokedAgentId + "  ",
            revokedCaseId
        ))
            .isInstanceOf(MandateViolationException.class)
            .hasMessageContaining("revoked");
        assertThat(disclosureRepository.findByCaseId(revokedCaseId)).isEmpty();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> revokedCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isZero();
        assertThat(auditService.findAuditTrailForEntity(revokedCaseId)).anyMatch(r ->
            "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && revokedAgentId.equals(r.actorId())
                && r.metadataJson().contains("mandate_revoked")
        );

        // 2. Unauthorized caller also leaves a durable REQUIRES_NEW DENIED audit record with trimmed actorId
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-intruder-78-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "  INTRUDER-78  ",
            "  " + revokedCaseId + "  "
        )).isInstanceOf(MandateViolationException.class);
        assertThat(auditService.findAuditTrailForEntity(revokedCaseId)).anyMatch(r ->
            "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && "INTRUDER-78".equals(r.actorId())
                && r.metadataJson().contains("unauthorized_caller")
        );

        // 3. Direct human customer remains authorized on their own case even after agent mandate revocation,
        // and whitespace-padded actorId/caseId replay cleanly under canonical normalization
        String customerKey = "idem-cust-norm-" + suffix;
        MurabahaJourneyService.ProfitRateDisclosureResult customerFirst = journeyService.discloseProfitRate(
            customerKey,
            UUID.randomUUID().toString(),
            null,
            "  " + customerId + "  ",
            "  " + revokedCaseId + "  "
        );
        MurabahaJourneyService.ProfitRateDisclosureResult customerReplay = journeyService.discloseProfitRate(
            customerKey,
            UUID.randomUUID().toString(),
            null,
            customerId,
            revokedCaseId
        );
        assertThat(customerFirst.caseId()).isEqualTo(revokedCaseId);
        assertThat(customerReplay.disclosureId()).isEqualTo(customerFirst.disclosureId());
        assertThat(disclosureRepository.findByCaseId(revokedCaseId)).isPresent();

        // 4. Expired delegated agent fails closed with MandateViolationException and durable REQUIRES_NEW DENIED audit
        mandateRepository.save(new AgentMandate(
            expiredMandateId,
            expiredAgentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            Instant.parse("2020-01-01T00:00:00Z")
        ));
        caseRepository.save(preparedCase(expiredCaseId, expiredMandateId, customerId));
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-expired-agent-" + suffix,
            UUID.randomUUID().toString(),
            null,
            expiredAgentId,
            expiredCaseId
        ))
            .isInstanceOf(MandateViolationException.class)
            .hasMessageContaining("expired");
        assertThat(disclosureRepository.findByCaseId(expiredCaseId)).isEmpty();
        assertThat(auditService.findAuditTrailForEntity(expiredCaseId)).anyMatch(r ->
            "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && expiredAgentId.equals(r.actorId())
                && r.metadataJson().contains("mandate_expired")
        );

        // 5. Engaged kill-switch cannot be bypassed via leading/trailing whitespace on actorId
        mandateRepository.save(new AgentMandate(
            normMandateId,
            normAgentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
        caseRepository.save(preparedCase(normCaseId, normMandateId, customerId));
        killSwitchService.engage(
            "idem-ks-engage-78-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AUDITOR-78",
            normAgentId,
            "MSF-78 kill-switch normalization test"
        );
        try {
            assertThatThrownBy(() -> journeyService.discloseProfitRate(
                "idem-ks-padded-" + suffix,
                UUID.randomUUID().toString(),
                null,
                "  " + normAgentId + "  ",
                normCaseId
            )).isInstanceOf(AgentKillSwitchEngagedException.class);
            assertThat(disclosureRepository.findByCaseId(normCaseId)).isEmpty();
        } finally {
            killSwitchService.release(
                "idem-ks-release-78-" + suffix,
                UUID.randomUUID().toString(),
                null,
                "AUDITOR-78",
                normAgentId,
                "MSF-78 test cleanup"
            );
        }

        // 6. After release, padded active agent succeeds cleanly and replays identically when unpadded
        String normKey = "idem-agent-norm-" + suffix;
        MurabahaJourneyService.ProfitRateDisclosureResult agentFirst = journeyService.discloseProfitRate(
            normKey,
            UUID.randomUUID().toString(),
            null,
            "  " + normAgentId + "  ",
            "  " + normCaseId + "  "
        );
        MurabahaJourneyService.ProfitRateDisclosureResult agentReplay = journeyService.discloseProfitRate(
            normKey,
            UUID.randomUUID().toString(),
            null,
            normAgentId,
            normCaseId
        );
        assertThat(agentFirst.caseId()).isEqualTo(normCaseId);
        assertThat(agentReplay.disclosureId()).isEqualTo(agentFirst.disclosureId());
        assertThat(auditService.findAuditTrailForEntity(normCaseId)).anyMatch(r ->
            "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                && AuditService.OUTCOME_ALLOWED.equals(r.outcome())
                && normAgentId.equals(r.actorId())
        );
    }

    @Test
    void enforcesMandateScopePolicyIdempotencyKeyNormalizationCaseIdValidationAndKillSwitchDeniedAudit() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String restrictedMandateId = "MND-MSF79-SCOPE-" + suffix;
        String restrictedCaseId = "CASE-MSF79-SCOPE-" + suffix;
        String restrictedAgentId = "AGENT-79-SCOPE-" + suffix;
        String activeMandateId = "MND-MSF79-OK-" + suffix;
        String activeCaseId = "CASE-MSF79-OK-" + suffix;
        String activeAgentId = "AGENT-79-OK-" + suffix;
        String customerId = "CUST-MSF79-" + suffix;

        // 1. Delegated agent lacking msf:murabaha:contract scope fails closed with durable REQUIRES_NEW DENIED audit
        mandateRepository.save(new AgentMandate(
            restrictedMandateId,
            restrictedAgentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
        caseRepository.save(preparedCase(restrictedCaseId, restrictedMandateId, customerId));

        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-scope-79-" + suffix,
            UUID.randomUUID().toString(),
            null,
            restrictedAgentId,
            restrictedCaseId
        ))
            .isInstanceOf(MandateViolationException.class)
            .hasMessageContaining("msf:murabaha:contract");
        assertThat(disclosureRepository.findByCaseId(restrictedCaseId)).isEmpty();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> restrictedCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isZero();
        assertThat(auditService.findAuditTrailForEntity(restrictedCaseId)).anyMatch(r ->
            "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && restrictedAgentId.equals(r.actorId())
                && r.metadataJson().contains("mandate_policy_violation")
        );

        // 2. Blank or null caseId fails fast with IllegalArgumentException instead of DB lookup
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-blank-case-" + suffix,
            UUID.randomUUID().toString(),
            null,
            customerId,
            "   "
        ))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("caseId");
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "idem-null-case-" + suffix,
            UUID.randomUUID().toString(),
            null,
            customerId,
            null
        ))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("caseId");

        // 3. Overlong Idempotency-Key (> 128 chars) fails fast with IllegalArgumentException before DB write
        mandateRepository.save(new AgentMandate(
            activeMandateId,
            activeAgentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
        caseRepository.save(preparedCase(activeCaseId, activeMandateId, customerId));
        assertThatThrownBy(() -> journeyService.discloseProfitRate(
            "k".repeat(129),
            UUID.randomUUID().toString(),
            null,
            customerId,
            activeCaseId
        ))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("128");
        assertThat(disclosureRepository.findByCaseId(activeCaseId)).isEmpty();

        // 4. Whitespace-padded Idempotency-Key normalizes identically to trimmed key with zero duplicate outbox/version bump
        String canonicalKey = "idem-ws-79-" + suffix;
        MurabahaJourneyService.ProfitRateDisclosureResult first = journeyService.discloseProfitRate(
            "  " + canonicalKey + "  ",
            UUID.randomUUID().toString(),
            null,
            customerId,
            activeCaseId
        );
        MurabahaJourneyService.ProfitRateDisclosureResult replay = journeyService.discloseProfitRate(
            canonicalKey,
            UUID.randomUUID().toString(),
            null,
            customerId,
            activeCaseId
        );
        assertThat(replay.disclosureId()).isEqualTo(first.disclosureId());
        assertThat(replay.disclosureDigest()).isEqualTo(first.disclosureDigest());
        assertThat(replay.disclosedAt()).isEqualTo(first.disclosedAt());
        assertThat(disclosureRepository.findByCaseId(activeCaseId).orElseThrow().getVersion()).isEqualTo(0L);
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> activeCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isEqualTo(1L);

        // 5. Engaged kill switch records durable REQUIRES_NEW DENIED audit for the target case
        killSwitchService.engage(
            "idem-ks-engage-79-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AUDITOR-79",
            activeAgentId,
            "MSF-79 kill-switch durable denied audit test"
        );
        try {
            assertThatThrownBy(() -> journeyService.discloseProfitRate(
                "idem-ks-audit-79-" + suffix,
                UUID.randomUUID().toString(),
                null,
                activeAgentId,
                activeCaseId
            )).isInstanceOf(AgentKillSwitchEngagedException.class);
            assertThat(auditService.findAuditTrailForEntity(activeCaseId)).anyMatch(r ->
                "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                    && AuditService.OUTCOME_DENIED.equals(r.outcome())
                    && activeAgentId.equals(r.actorId())
                    && r.metadataJson().contains("agent_kill_switch_engaged")
            );
        } finally {
            killSwitchService.release(
                "idem-ks-release-79-" + suffix,
                UUID.randomUUID().toString(),
                null,
                "AUDITOR-79",
                activeAgentId,
                "MSF-79 test cleanup"
            );
        }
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
