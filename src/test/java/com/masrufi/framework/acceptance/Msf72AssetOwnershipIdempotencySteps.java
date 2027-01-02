package com.masrufi.framework.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.infrastructure.persistence.murabaha.AssetOwnershipReceiptJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.AssetOwnershipReceiptSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import jakarta.persistence.Version;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Executable Cucumber step definitions for MSF-72 pre-sale asset ownership verification idempotency
 * and Sharia audit log, wired directly to the live Testcontainers PostgreSQL + Kafka stack.
 */
public class Msf72AssetOwnershipIdempotencySteps {

    private static final Path MURABAHA_ASYNCAPI_PATH =
        Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml");
    private static final Instant MANDATE_EXPIRY = Instant.parse("2028-12-31T00:00:00Z");

    private final MurabahaJourneyService journeyService;
    private final AgentMandateRepositoryPort mandateRepository;
    private final MurabahaCaseRepositoryPort caseRepository;
    private final ShariaBoardRuleCatalog ruleCatalog;
    private final AssetOwnershipReceiptSpringDataRepository receiptRepository;
    private final OutboxEventSpringDataRepository outboxRepository;

    private String currentCaseId;
    private String currentAgentId;
    private String recordedIdempotencyKey;
    private String recordedAcquisitionRef;
    private String recordedEvidenceRef;
    private MurabahaJourneyService.AssetOwnershipVerificationResult firstResult;
    private MurabahaJourneyService.AssetOwnershipVerificationResult replayResult;
    private Throwable lastFailure;

    public Msf72AssetOwnershipIdempotencySteps(
        MurabahaJourneyService journeyService,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        ShariaBoardRuleCatalog ruleCatalog,
        AssetOwnershipReceiptSpringDataRepository receiptRepository,
        OutboxEventSpringDataRepository outboxRepository
    ) {
        this.journeyService = journeyService;
        this.mandateRepository = mandateRepository;
        this.caseRepository = caseRepository;
        this.ruleCatalog = ruleCatalog;
        this.receiptRepository = receiptRepository;
        this.outboxRepository = outboxRepository;
    }

    @Given("the MSF service domain follows choreography reference {string}")
    public void theMsfServiceDomainFollowsChoreographyReference(String refPath) {
        assertThat(Files.isRegularFile(Path.of(refPath)))
            .as("Choreography reference must exist: " + refPath)
            .isTrue();
    }

    @When("a valid domain request for {string} is processed")
    public void aValidDomainRequestForIsProcessed(String cardId) {
        String suffix = setupShariaApprovedCase(cardId, "SUP-MSF72");
        recordedIdempotencyKey = "idem-" + cardId + "-" + suffix;
        recordedAcquisitionRef = "ACQ-" + cardId + "-" + suffix;
        recordedEvidenceRef = "RCPT-" + cardId + "-" + suffix;

        lastFailure = null;
        firstResult = journeyService.verifyPreSaleAssetOwnership(
            recordedIdempotencyKey,
            UUID.randomUUID().toString(),
            null,
            currentAgentId,
            currentCaseId,
            "SUP-MSF72",
            recordedAcquisitionRef,
            recordedEvidenceRef
        );
        replayResult = journeyService.verifyPreSaleAssetOwnership(
            recordedIdempotencyKey,
            UUID.randomUUID().toString(),
            null,
            currentAgentId,
            currentCaseId,
            "SUP-MSF72",
            recordedAcquisitionRef,
            recordedEvidenceRef
        );
    }

    @Then("the operation completes atomically and records an auditable outcome")
    public void theOperationCompletesAtomicallyAndRecordsAnAuditableOutcome() throws IOException {
        assertThat(lastFailure).isNull();
        assertThat(firstResult).isNotNull();
        assertThat(replayResult).isNotNull();
        assertThat(replayResult.receiptId()).isEqualTo(firstResult.receiptId());
        assertThat(replayResult.receiptDigest()).isEqualTo(firstResult.receiptDigest());
        assertThat(firstResult.verified()).isTrue();

        AssetOwnershipReceiptJpaEntity persisted = receiptRepository.findByCaseId(currentCaseId).orElseThrow();
        assertThat(persisted.getReceiptId()).isEqualTo(firstResult.receiptId());
        assertThat(persisted.getReceiptDigest()).isEqualTo(firstResult.receiptDigest());
        assertThat(persisted.getVersion()).isEqualTo(0L);
        assertThat(caseRepository.findById(currentCaseId).orElseThrow().isFinancierAssetOwned()).isTrue();
        assertThat(Arrays.stream(MurabahaFinancingCaseJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class))).isTrue();
        assertThat(Arrays.stream(AssetOwnershipReceiptJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class))).isTrue();

        List<OutboxEventJpaEntity> caseEvents = outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && ("evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType())
                    || "evt.msf.murabaha.audit.v1".equals(e.getCeType())))
            .toList();
        assertThat(caseEvents.stream()
            .filter(e -> "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .count()).isEqualTo(1L);
        assertThat(caseEvents.stream()
            .filter(e -> "evt.msf.murabaha.audit.v1".equals(e.getCeType()))
            .count()).isEqualTo(1L);
        assertEventsConformToAsyncApi(caseEvents);
    }

    @Given("a malformed or out-of-policy request for {string}")
    public void aMalformedOrOutOfPolicyRequestFor(String cardId) {
        setupShariaApprovedCase(cardId, "SUP-MSF72");
    }

    @When("the MSF domain validates the request")
    public void theMsfDomainValidatesTheRequest() {
        firstResult = null;
        replayResult = null;
        lastFailure = null;
        try {
            firstResult = journeyService.verifyPreSaleAssetOwnership(
                "idem-bad-" + UUID.randomUUID().toString().substring(0, 8),
                UUID.randomUUID().toString(),
                null,
                currentAgentId,
                currentCaseId,
                "SUP-MSF72",
                "ACQ-BAD",
                ""
            );
        } catch (Throwable ex) {
            lastFailure = ex;
        }
    }

    @Then("it fails closed with an explicit error and zero state corruption")
    public void itFailsClosedWithAnExplicitErrorAndZeroStateCorruption() throws IOException {
        assertThat(firstResult).isNull();
        assertThat(lastFailure).isInstanceOf(MurabahaStateConflictException.class);
        assertThat(receiptRepository.findByCaseId(currentCaseId)).isEmpty();
        assertThat(caseRepository.findById(currentCaseId).orElseThrow().isFinancierAssetOwned()).isFalse();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .count()).isZero();
        List<OutboxEventJpaEntity> deniedAudits = outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.audit.v1".equals(e.getCeType())
                && e.getPayloadJson().contains("\"decisionStage\":\"VERIFY_PRE_SALE_ASSET_OWNERSHIP\"")
                && e.getPayloadJson().contains("\"outcome\":\"DENIED\""))
            .toList();
        assertThat(deniedAudits).hasSize(1);
        assertEventsConformToAsyncApi(deniedAudits);
    }

    @Given("a verified Murabaha asset ownership receipt for {string} with a recorded idempotency key")
    public void aVerifiedMurabahaAssetOwnershipReceiptWithARecordedIdempotencyKey(String cardId) {
        String suffix = setupShariaApprovedCase(cardId, "SUP-MSF72");
        recordedIdempotencyKey = "idem-shared-" + cardId + "-" + suffix;
        recordedAcquisitionRef = "ACQ-ORIG-" + suffix;
        recordedEvidenceRef = "RCPT-ORIG-" + suffix;

        firstResult = journeyService.verifyPreSaleAssetOwnership(
            recordedIdempotencyKey,
            UUID.randomUUID().toString(),
            null,
            currentAgentId,
            currentCaseId,
            "SUP-MSF72",
            recordedAcquisitionRef,
            recordedEvidenceRef
        );
        assertThat(firstResult).isNotNull();
    }

    @When("the same idempotency key is reused with a different ownership evidence payload")
    public void theSameIdempotencyKeyIsReusedWithADifferentOwnershipEvidencePayload() {
        replayResult = null;
        lastFailure = null;
        try {
            replayResult = journeyService.verifyPreSaleAssetOwnership(
                recordedIdempotencyKey,
                UUID.randomUUID().toString(),
                null,
                currentAgentId,
                currentCaseId,
                "SUP-MSF72",
                recordedAcquisitionRef,
                "RCPT-CONFLICTING-" + UUID.randomUUID().toString().substring(0, 8)
            );
        } catch (Throwable ex) {
            lastFailure = ex;
        }
    }

    @Then("it fails closed with an idempotency conflict and zero state corruption")
    public void itFailsClosedWithAnIdempotencyConflictAndZeroStateCorruption() {
        assertThat(replayResult).isNull();
        assertThat(lastFailure).isInstanceOf(IdempotencyConflictException.class);
        AssetOwnershipReceiptJpaEntity persisted = receiptRepository.findByCaseId(currentCaseId).orElseThrow();
        assertThat(persisted.getOwnershipEvidenceRef()).isEqualTo(recordedEvidenceRef);
        assertThat(persisted.getVersion()).isEqualTo(0L);
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .count()).isEqualTo(1L);
    }

    private String setupShariaApprovedCase(String cardId, String supplierRef) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        currentCaseId = "CASE-" + cardId + "-" + suffix;
        String mandateId = "MND-" + cardId + "-" + suffix;
        String customerId = "CUST-" + cardId + "-" + suffix;
        currentAgentId = "AGENT-" + cardId + "-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            currentAgentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));

        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            currentCaseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Electric Fleet Van",
            supplierRef,
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        caseRepository.save(financingCase);
        return suffix;
    }

    private static void assertEventsConformToAsyncApi(List<OutboxEventJpaEntity> events) throws IOException {
        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator();
        List<MurabahaContractCompatibilityValidator.EventEnvelope> envelopes = events.stream()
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
        assertThat(validator.validateAsyncApiEvents(MURABAHA_ASYNCAPI_PATH, envelopes))
            .as("All emitted MSF-72 outbox events must conform strictly to AsyncAPI 3.0")
            .isEmpty();
    }
}
