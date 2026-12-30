package com.masrufi.framework.acceptance.msf43;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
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
 * Executable Cucumber step definitions for MSF-43 pre-sale asset ownership verification and Sharia audit log,
 * wired directly to the live Testcontainers PostgreSQL + Kafka + Transactional Outbox stack.
 */
public class Msf43StandaloneSteps {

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
    private MurabahaJourneyService.AssetOwnershipVerificationResult lastResult;
    private Throwable lastFailure;

    public Msf43StandaloneSteps(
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
            "SUP-MSF43",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        caseRepository.save(financingCase);

        lastFailure = null;
        lastResult = journeyService.verifyPreSaleAssetOwnership(
            "idem-" + cardId + "-" + suffix,
            UUID.randomUUID().toString(),
            null,
            currentAgentId,
            currentCaseId,
            "SUP-MSF43",
            "ACQ-" + cardId + "-" + suffix,
            "RCPT-" + cardId + "-" + suffix
        );
    }

    @Then("the operation completes atomically and records an auditable outcome")
    public void theOperationCompletesAtomicallyAndRecordsAnAuditableOutcome() throws IOException {
        assertThat(lastFailure).isNull();
        assertThat(lastResult).isNotNull();
        assertThat(lastResult.verified()).isTrue();

        AssetOwnershipReceiptJpaEntity persisted = receiptRepository.findByCaseId(currentCaseId).orElseThrow();
        assertThat(persisted.getReceiptId()).isEqualTo(lastResult.receiptId());
        assertThat(persisted.getReceiptDigest()).isEqualTo(lastResult.receiptDigest());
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

        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator();
        List<MurabahaContractCompatibilityValidator.EventEnvelope> envelopes = caseEvents.stream()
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
        assertThat(validator.validateAsyncApiEvents(MURABAHA_ASYNCAPI_PATH, envelopes)).isEmpty();
    }

    @Given("a malformed or out-of-policy request for {string}")
    public void aMalformedOrOutOfPolicyRequestFor(String cardId) {
        setupShariaApprovedCase(cardId, "SUP-MSF43");
    }

    @Given("a Sharia-approved Murabaha request for {string} expecting supplier {string}")
    public void aShariaApprovedMurabahaRequestExpectingSupplier(String cardId, String supplierRef) {
        setupShariaApprovedCase(cardId, supplierRef);
    }

    @When("the MSF domain validates the request")
    public void theMsfDomainValidatesTheRequest() {
        lastResult = null;
        lastFailure = null;
        try {
            lastResult = journeyService.verifyPreSaleAssetOwnership(
                "idem-bad-" + UUID.randomUUID().toString().substring(0, 8),
                UUID.randomUUID().toString(),
                null,
                currentAgentId,
                currentCaseId,
                "SUP-MSF43",
                "ACQ-BAD",
                ""
            );
        } catch (Throwable ex) {
            lastFailure = ex;
        }
    }

    @When("asset ownership verification is attempted with mismatched supplier {string}")
    public void assetOwnershipVerificationIsAttemptedWithMismatchedSupplier(String supplierRef) {
        lastResult = null;
        lastFailure = null;
        try {
            lastResult = journeyService.verifyPreSaleAssetOwnership(
                "idem-mismatch-" + UUID.randomUUID().toString().substring(0, 8),
                UUID.randomUUID().toString(),
                null,
                currentAgentId,
                currentCaseId,
                supplierRef,
                "ACQ-MISMATCH",
                "RCPT-MISMATCH"
            );
        } catch (Throwable ex) {
            lastFailure = ex;
        }
    }

    @Then("it fails closed with an explicit error and zero state corruption")
    public void itFailsClosedWithAnExplicitErrorAndZeroStateCorruption() {
        assertThat(lastResult).isNull();
        assertThat(lastFailure).isInstanceOf(MurabahaStateConflictException.class);
        assertThat(receiptRepository.findByCaseId(currentCaseId)).isEmpty();
        assertThat(caseRepository.findById(currentCaseId).orElseThrow().isFinancierAssetOwned()).isFalse();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .count()).isZero();
    }

    private void setupShariaApprovedCase(String cardId, String supplierRef) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        currentCaseId = "CASE-" + cardId + "-BAD-" + suffix;
        String mandateId = "MND-" + cardId + "-BAD-" + suffix;
        String customerId = "CUST-" + cardId + "-BAD-" + suffix;
        currentAgentId = "AGENT-" + cardId + "-BAD-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            currentAgentId,
            customerId,
            Set.of("msf:murabaha:request"),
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
            "Sedan",
            supplierRef,
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        caseRepository.save(financingCase);
    }
}
