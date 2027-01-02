package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.audit.SecurityAuditLogRecord;
import com.masrufi.framework.application.audit.SecurityAuditLogRepositoryPort;
import com.masrufi.framework.application.service.IdempotencyConflictException;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

@SpringBootTest
class MurabahaAssetOwnershipIdempotencyIntegrationTest {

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
    private AssetOwnershipReceiptSpringDataRepository receiptRepository;

    @Autowired
    private OutboxEventSpringDataRepository outboxRepository;

    @Autowired
    private SecurityAuditLogRepositoryPort auditLogRepository;

    @Test
    void enforcesIdempotentReplayConflictDetectionBoundedScopeOptimisticLockingAndAsyncApi() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseIdA = "CASE-MSF72-A-" + suffix;
        String caseIdB = "CASE-MSF72-B-" + suffix;
        String mandateId = "MND-MSF72-" + suffix;
        String customerId = "CUST-MSF72-" + suffix;
        // Deliberately > 50 chars so raw prefix+actorId would exceed VARCHAR(64) without bounded hashing
        String longAgentId = "AGENT-MSF72-INSTITUTIONAL-" + UUID.randomUUID();
        String acqRef = "ACQ-MSF72-" + suffix;
        String evidenceRef = "RCPT-OWN-MSF72-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            longAgentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));

        caseRepository.save(shariaApprovedCase(caseIdA, mandateId, customerId));
        caseRepository.save(shariaApprovedCase(caseIdB, mandateId, customerId));

        String sharedKey = "idem-msf72-" + suffix;
        MurabahaJourneyService.AssetOwnershipVerificationResult first =
            journeyService.verifyPreSaleAssetOwnership(
                sharedKey,
                UUID.randomUUID().toString(),
                null,
                longAgentId,
                caseIdA,
                "SUP-MSF72",
                acqRef,
                evidenceRef
            );

        assertThat(first.verified()).isTrue();
        assertThat(first.supplierRef()).isEqualTo("SUP-MSF72");
        assertThat(first.receiptDigest()).hasSize(64);

        // 1. Exact & whitespace-normalized idempotent replay returns cached receipt with zero duplicate outbox events
        MurabahaJourneyService.AssetOwnershipVerificationResult replay =
            journeyService.verifyPreSaleAssetOwnership(
                sharedKey,
                UUID.randomUUID().toString(),
                null,
                longAgentId,
                caseIdA,
                " SUP-MSF72 ",
                " " + acqRef + " ",
                " " + evidenceRef + " "
            );
        assertThat(replay.receiptId()).isEqualTo(first.receiptId());
        assertThat(replay.receiptDigest()).isEqualTo(first.receiptDigest());
        assertThat(replay.verifiedAt()).isEqualTo(first.verifiedAt());

        // 2. Reusing the same idempotency key for a different case or evidence payload fails closed (409)
        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            sharedKey,
            UUID.randomUUID().toString(),
            null,
            longAgentId,
            caseIdB,
            "SUP-MSF72",
            acqRef,
            evidenceRef
        )).isInstanceOf(IdempotencyConflictException.class);
        assertThat(receiptRepository.findByCaseId(caseIdB)).isEmpty();

        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            sharedKey,
            UUID.randomUUID().toString(),
            null,
            longAgentId,
            caseIdA,
            "SUP-MSF72",
            acqRef,
            "OTHER-RCPT-" + suffix
        )).isInstanceOf(IdempotencyConflictException.class);

        // 3. Blank idempotency key or blank actor fails closed
        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "   ",
            UUID.randomUUID().toString(),
            null,
            longAgentId,
            caseIdA,
            "SUP-MSF72",
            acqRef,
            evidenceRef
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-blank-actor-" + suffix,
            UUID.randomUUID().toString(),
            null,
            " ",
            caseIdA,
            "SUP-MSF72",
            acqRef,
            evidenceRef
        )).isInstanceOf(IllegalArgumentException.class);

        // 4. Verify all persisted AssetOwnershipReceiptJpaEntity getters
        AssetOwnershipReceiptJpaEntity persisted = receiptRepository.findByCaseId(caseIdA).orElseThrow();
        assertThat(persisted.getReceiptId()).isEqualTo(first.receiptId());
        assertThat(persisted.getCaseId()).isEqualTo(caseIdA);
        assertThat(persisted.getSupplierRef()).isEqualTo("SUP-MSF72");
        assertThat(persisted.getAcquisitionRef()).isEqualTo(acqRef);
        assertThat(persisted.getOwnershipEvidenceRef()).isEqualTo(evidenceRef);
        assertThat(persisted.isVerified()).isTrue();
        assertThat(persisted.getShariaRuleVersion()).isEqualTo("SB-MUR-2026.1");
        assertThat(persisted.getReceiptDigest()).isEqualTo(first.receiptDigest());
        assertThat(persisted.getVerifiedAt()).isNotNull();
        assertThat(persisted.getVersion()).isEqualTo(0L);

        // 5. Matching reverification under a new idempotency key by customer preserves receiptId,
        // bumps @Version, and audits actorType=CUSTOMER
        MurabahaJourneyService.AssetOwnershipVerificationResult reverified =
            journeyService.verifyPreSaleAssetOwnership(
                "idem-msf72-reverify-" + suffix,
                UUID.randomUUID().toString(),
                null,
                customerId,
                caseIdA,
                "SUP-MSF72",
                acqRef,
                evidenceRef
            );
        assertThat(reverified.receiptId()).isEqualTo(first.receiptId());
        AssetOwnershipReceiptJpaEntity updated = receiptRepository.findByCaseId(caseIdA).orElseThrow();
        assertThat(updated.getVersion()).isEqualTo(1L);

        // 6. Reject invalid reverification args and enforce live JPA @Version optimistic locking conflict
        assertThatThrownBy(() -> updated.recordReverification(" ", Instant.now()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> updated.recordReverification(first.receiptDigest(), null))
            .isInstanceOf(IllegalArgumentException.class);
        AssetOwnershipReceiptJpaEntity staleA = receiptRepository.findByCaseId(caseIdA).orElseThrow();
        AssetOwnershipReceiptJpaEntity staleB = receiptRepository.findByCaseId(caseIdA).orElseThrow();
        staleA.recordReverification(first.receiptDigest(), Instant.now().plusSeconds(10));
        receiptRepository.saveAndFlush(staleA);
        staleB.recordReverification(first.receiptDigest(), Instant.now().plusSeconds(20));
        assertThatThrownBy(() -> receiptRepository.saveAndFlush(staleB))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // 7. Conflicting evidence under a new key fails closed without overwriting persisted receipt
        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-msf72-conflict-" + suffix,
            UUID.randomUUID().toString(),
            null,
            longAgentId,
            caseIdA,
            "SUP-MSF72",
            acqRef,
            "DIFFERENT-EVIDENCE-" + suffix
        ))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("conflicting evidence");
        assertThat(receiptRepository.findByCaseId(caseIdA).orElseThrow().getOwnershipEvidenceRef())
            .isEqualTo(evidenceRef);

        // 8. Validate exact outbox event count (2 total: initial + reverification; 0 from replay) & AsyncAPI 3.0
        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseIdA.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(2);
        assertThat(events.get(0).getPayloadJson()).contains(first.receiptId()).contains(evidenceRef);
        assertThat(events.get(1).getPayloadJson()).contains(first.receiptId());

        List<OutboxEventJpaEntity> auditEvents = outboxRepository.findAll().stream()
            .filter(e -> caseIdA.equals(e.getPartitionKey())
                && "evt.msf.murabaha.audit.v1".equals(e.getCeType())
                && e.getPayloadJson().contains("VERIFY_PRE_SALE_ASSET_OWNERSHIP"))
            .toList();
        assertThat(auditEvents).hasSize(3);
        assertThat(auditEvents.stream().filter(e -> e.getPayloadJson().contains("\"outcome\":\"ALLOWED\"")).count())
            .isEqualTo(2L);
        assertThat(auditEvents.stream().filter(e -> e.getPayloadJson().contains("\"outcome\":\"DENIED\"")).count())
            .isEqualTo(1L);
        assertThat(auditEvents.stream().anyMatch(e -> e.getPayloadJson().contains("\"actorType\":\"AGENT\""))).isTrue();
        assertThat(auditEvents.stream().anyMatch(e -> e.getPayloadJson().contains("\"actorType\":\"CUSTOMER\""))).isTrue();

        List<OutboxEventJpaEntity> allContractEvents = new ArrayList<>(events);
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
    void rejectsMissingOwnershipReceiptAndUnauthorizedCallerFailClosedWithZeroStateCorruption() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF72-FAIL-" + suffix;
        String mandateId = "MND-MSF72-FAIL-" + suffix;
        String customerId = "CUST-MSF72-FAIL-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-72",
            customerId,
            Set.of("msf:murabaha:request"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
        caseRepository.save(shariaApprovedCase(caseId, mandateId, customerId));

        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-msf72-unauth-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "INTRUDER-72",
            caseId,
            "SUP-MSF72",
            "ACQ-MSF72-" + suffix,
            "RCPT-MSF72-" + suffix
        )).isInstanceOf(MandateViolationException.class);

        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-msf72-fail-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "AGENT-72",
            caseId,
            "SUP-MSF72",
            "ACQ-MSF72-" + suffix,
            ""
        )).isInstanceOf(MurabahaStateConflictException.class);

        assertThat(receiptRepository.findByCaseId(caseId)).isEmpty();
        assertThat(caseRepository.findById(caseId).orElseThrow().isFinancierAssetOwned()).isFalse();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .count()).isZero();
    }

    @Test
    void durablyPersistsDeniedShariaAuditAndOutboxWithoutCorruptingStateOnRejectionOrConflict() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF72-AUDIT-" + suffix;
        String mandateId = "MND-MSF72-AUDIT-" + suffix;
        String customerId = "CUST-MSF72-AUDIT-" + suffix;
        String agentId = "AGENT-MSF72-AUDIT-" + suffix;
        String acqRef = "ACQ-AUDIT-" + suffix;
        String evidenceRef = "RCPT-AUDIT-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            agentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
        caseRepository.save(shariaApprovedCase(caseId, mandateId, customerId));

        // 1. Unauthorized caller rolls back business tx yet durably commits DENIED audit via REQUIRES_NEW
        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-unauth-audit-" + suffix,
            UUID.randomUUID().toString(),
            null,
            "INTRUDER-AUDIT-" + suffix,
            caseId,
            "SUP-MSF72",
            acqRef,
            evidenceRef
        )).isInstanceOf(MandateViolationException.class);
        assertThat(receiptRepository.findByCaseId(caseId)).isEmpty();
        assertThat(auditLogRepository.findByEntityId(caseId))
            .anyMatch(r -> "VERIFY_PRE_SALE_ASSET_OWNERSHIP".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && ("INTRUDER-AUDIT-" + suffix).equals(r.actorId()));

        // 2. Missing ownership evidence fails closed and durably commits DENIED audit outbox + log
        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-missing-audit-" + suffix,
            UUID.randomUUID().toString(),
            null,
            agentId,
            caseId,
            "SUP-MSF72",
            acqRef,
            "   "
        )).isInstanceOf(MurabahaStateConflictException.class);
        assertThat(receiptRepository.findByCaseId(caseId)).isEmpty();
        assertThat(caseRepository.findById(caseId).orElseThrow().isFinancierAssetOwned()).isFalse();

        List<OutboxEventJpaEntity> missingDeniedOutbox = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.audit.v1".equals(e.getCeType())
                && e.getPayloadJson().contains("\"decisionStage\":\"VERIFY_PRE_SALE_ASSET_OWNERSHIP\"")
                && e.getPayloadJson().contains("\"outcome\":\"DENIED\""))
            .toList();
        assertThat(missingDeniedOutbox).hasSize(1);
        assertThat(auditLogRepository.findByEntityId(caseId))
            .anyMatch(r -> "VERIFY_PRE_SALE_ASSET_OWNERSHIP".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && agentId.equals(r.actorId()));

        // 3. Valid verification succeeds, then conflicting evidence under a new key commits DENIED audit with zero state corruption
        MurabahaJourneyService.AssetOwnershipVerificationResult verified =
            journeyService.verifyPreSaleAssetOwnership(
                "idem-ok-audit-" + suffix,
                UUID.randomUUID().toString(),
                null,
                agentId,
                caseId,
                "SUP-MSF72",
                acqRef,
                evidenceRef
            );
        assertThat(verified.verified()).isTrue();

        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-conflict-audit-" + suffix,
            UUID.randomUUID().toString(),
            null,
            agentId,
            caseId,
            "SUP-MSF72",
            acqRef,
            "CONFLICTING-RCPT-" + suffix
        ))
            .isInstanceOf(MurabahaStateConflictException.class)
            .hasMessageContaining("conflicting evidence");

        AssetOwnershipReceiptJpaEntity persisted = receiptRepository.findByCaseId(caseId).orElseThrow();
        assertThat(persisted.getOwnershipEvidenceRef()).isEqualTo(evidenceRef);
        assertThat(persisted.getVersion()).isEqualTo(0L);
        assertThat(caseRepository.findById(caseId).orElseThrow().getAssetOwnershipEvidenceRef())
            .isEqualTo(evidenceRef);

        List<OutboxEventJpaEntity> allDeniedOutbox = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.audit.v1".equals(e.getCeType())
                && e.getPayloadJson().contains("\"decisionStage\":\"VERIFY_PRE_SALE_ASSET_OWNERSHIP\"")
                && e.getPayloadJson().contains("\"outcome\":\"DENIED\""))
            .toList();
        assertThat(allDeniedOutbox).hasSize(2);

        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator();
        List<MurabahaContractCompatibilityValidator.EventEnvelope> envelopes = allDeniedOutbox.stream()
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
    void rejectsRevokedAndExpiredAgentMandatesWithDurableDeniedAuditAndNormalizesActorId() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        // 1. Revoked agent mandate fails closed with durable REQUIRES_NEW DENIED audit and zero state corruption
        String revokedCaseId = "CASE-MSF76-REV-" + suffix;
        String revokedMandateId = "MND-MSF76-REV-" + suffix;
        String revokedCustomerId = "CUST-MSF76-REV-" + suffix;
        String revokedAgentId = "AGENT-MSF76-REV-" + suffix;
        AgentMandate revokedMandate = new AgentMandate(
            revokedMandateId,
            revokedAgentId,
            revokedCustomerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        );
        revokedMandate.revoke();
        mandateRepository.save(revokedMandate);
        caseRepository.save(shariaApprovedCase(revokedCaseId, revokedMandateId, revokedCustomerId));

        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-revoked-" + suffix,
            UUID.randomUUID().toString(),
            null,
            revokedAgentId,
            revokedCaseId,
            "SUP-MSF72",
            "ACQ-REV-" + suffix,
            "RCPT-REV-" + suffix
        ))
            .isInstanceOf(MandateViolationException.class)
            .hasMessageContaining("revoked");
        assertThat(receiptRepository.findByCaseId(revokedCaseId)).isEmpty();
        assertThat(caseRepository.findById(revokedCaseId).orElseThrow().isFinancierAssetOwned()).isFalse();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> revokedCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .count()).isZero();
        assertThat(auditLogRepository.findByEntityId(revokedCaseId))
            .anyMatch(r -> "VERIFY_PRE_SALE_ASSET_OWNERSHIP".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && revokedAgentId.equals(r.actorId()));

        // Customer acting directly on their own case still succeeds even after revoking the delegated agent mandate
        MurabahaJourneyService.AssetOwnershipVerificationResult customerResult =
            journeyService.verifyPreSaleAssetOwnership(
                "idem-revoked-cust-" + suffix,
                UUID.randomUUID().toString(),
                null,
                revokedCustomerId,
                revokedCaseId,
                "SUP-MSF72",
                "ACQ-REV-" + suffix,
                "RCPT-REV-" + suffix
            );
        assertThat(customerResult.verified()).isTrue();

        // 2. Expired agent mandate fails closed with durable REQUIRES_NEW DENIED audit and zero state corruption
        String expiredCaseId = "CASE-MSF76-EXP-" + suffix;
        String expiredMandateId = "MND-MSF76-EXP-" + suffix;
        String expiredCustomerId = "CUST-MSF76-EXP-" + suffix;
        String expiredAgentId = "AGENT-MSF76-EXP-" + suffix;
        mandateRepository.save(new AgentMandate(
            expiredMandateId,
            expiredAgentId,
            expiredCustomerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            Instant.parse("2020-01-01T00:00:00Z")
        ));
        caseRepository.save(shariaApprovedCase(expiredCaseId, expiredMandateId, expiredCustomerId));

        assertThatThrownBy(() -> journeyService.verifyPreSaleAssetOwnership(
            "idem-expired-" + suffix,
            UUID.randomUUID().toString(),
            null,
            expiredAgentId,
            expiredCaseId,
            "SUP-MSF72",
            "ACQ-EXP-" + suffix,
            "RCPT-EXP-" + suffix
        ))
            .isInstanceOf(MandateViolationException.class)
            .hasMessageContaining("expired");
        assertThat(receiptRepository.findByCaseId(expiredCaseId)).isEmpty();
        assertThat(caseRepository.findById(expiredCaseId).orElseThrow().isFinancierAssetOwned()).isFalse();
        assertThat(auditLogRepository.findByEntityId(expiredCaseId))
            .anyMatch(r -> "VERIFY_PRE_SALE_ASSET_OWNERSHIP".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && expiredAgentId.equals(r.actorId()));

        // 3. Whitespace-padded actorId is normalized consistently across authorization, audit, and idempotent replay
        String normCaseId = "CASE-MSF76-NORM-" + suffix;
        String normMandateId = "MND-MSF76-NORM-" + suffix;
        String normCustomerId = "CUST-MSF76-NORM-" + suffix;
        String normAgentId = "AGENT-MSF76-NORM-" + suffix;
        mandateRepository.save(new AgentMandate(
            normMandateId,
            normAgentId,
            normCustomerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
        caseRepository.save(shariaApprovedCase(normCaseId, normMandateId, normCustomerId));

        String normKey = "idem-norm-" + suffix;
        MurabahaJourneyService.AssetOwnershipVerificationResult padded =
            journeyService.verifyPreSaleAssetOwnership(
                normKey,
                UUID.randomUUID().toString(),
                null,
                "  " + normAgentId + "  ",
                normCaseId,
                "SUP-MSF72",
                "ACQ-NORM-" + suffix,
                "RCPT-NORM-" + suffix
            );
        MurabahaJourneyService.AssetOwnershipVerificationResult trimmedReplay =
            journeyService.verifyPreSaleAssetOwnership(
                normKey,
                UUID.randomUUID().toString(),
                null,
                normAgentId,
                normCaseId,
                "SUP-MSF72",
                "ACQ-NORM-" + suffix,
                "RCPT-NORM-" + suffix
            );
        assertThat(padded.verified()).isTrue();
        assertThat(trimmedReplay.receiptId()).isEqualTo(padded.receiptId());
        assertThat(auditLogRepository.findByEntityId(normCaseId))
            .anyMatch(r -> "VERIFY_PRE_SALE_ASSET_OWNERSHIP".equals(r.eventType())
                && AuditService.OUTCOME_ALLOWED.equals(r.outcome())
                && normAgentId.equals(r.actorId()));
    }

    private MurabahaFinancingCase shariaApprovedCase(String caseId, String mandateId, String customerId) {
        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Electric Fleet Van",
            "SUP-MSF72",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        return financingCase;
    }
}
