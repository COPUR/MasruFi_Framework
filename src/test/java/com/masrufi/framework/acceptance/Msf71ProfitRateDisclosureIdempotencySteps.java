package com.masrufi.framework.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureSpringDataRepository;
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
 * Executable Cucumber step definitions for MSF-71 Murabaha profit-rate disclosure idempotency
 * and Sharia compliance gate, wired directly to the live Testcontainers PostgreSQL + Kafka stack.
 */
public class Msf71ProfitRateDisclosureIdempotencySteps {

    private static final Path MURABAHA_ASYNCAPI_PATH =
        Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml");
    private static final Instant MANDATE_EXPIRY = Instant.parse("2028-12-31T00:00:00Z");

    private final MurabahaJourneyService journeyService;
    private final AgentMandateRepositoryPort mandateRepository;
    private final MurabahaCaseRepositoryPort caseRepository;
    private final ShariaBoardRuleCatalog ruleCatalog;
    private final ProfitRateDisclosureSpringDataRepository disclosureRepository;
    private final OutboxEventSpringDataRepository outboxRepository;

    private String currentCaseId;
    private String secondCaseId;
    private String currentMandateId;
    private String currentCustomerId;
    private String recordedIdempotencyKey;
    private long expectedMarkupMinor;
    private long expectedTotalSaleMinor;
    private MurabahaJourneyService.ProfitRateDisclosureResult firstResult;
    private MurabahaJourneyService.ProfitRateDisclosureResult replayResult;
    private Throwable lastFailure;

    public Msf71ProfitRateDisclosureIdempotencySteps(
        MurabahaJourneyService journeyService,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        ShariaBoardRuleCatalog ruleCatalog,
        ProfitRateDisclosureSpringDataRepository disclosureRepository,
        OutboxEventSpringDataRepository outboxRepository
    ) {
        this.journeyService = journeyService;
        this.mandateRepository = mandateRepository;
        this.caseRepository = caseRepository;
        this.ruleCatalog = ruleCatalog;
        this.disclosureRepository = disclosureRepository;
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
        currentMandateId = "MND-" + cardId + "-" + suffix;
        currentCustomerId = "CUST-" + cardId + "-" + suffix;
        recordedIdempotencyKey = "idem-" + cardId + "-" + suffix;

        saveMandate(currentMandateId, "AGENT-71", currentCustomerId);
        MurabahaFinancingCase financingCase = createPreparedCaseWithOwnership(
            currentCaseId,
            currentMandateId,
            currentCustomerId
        );
        expectedMarkupMinor = financingCase.getMarkupMinor();
        expectedTotalSaleMinor = financingCase.getTotalSaleMinor();
        caseRepository.save(financingCase);

        lastFailure = null;
        firstResult = journeyService.discloseProfitRate(
            recordedIdempotencyKey,
            UUID.randomUUID().toString(),
            null,
            currentCustomerId,
            currentCaseId
        );
        replayResult = journeyService.discloseProfitRate(
            recordedIdempotencyKey,
            UUID.randomUUID().toString(),
            null,
            currentCustomerId,
            currentCaseId
        );
    }

    @Then("the operation completes atomically and records an auditable outcome")
    public void theOperationCompletesAtomicallyAndRecordsAnAuditableOutcome() throws IOException {
        assertThat(lastFailure).isNull();
        assertThat(firstResult).isNotNull();
        assertThat(replayResult).isNotNull();
        assertThat(replayResult.disclosureId()).isEqualTo(firstResult.disclosureId());
        assertThat(replayResult.disclosureDigest()).isEqualTo(firstResult.disclosureDigest());
        assertThat(firstResult.costPriceMinor() + firstResult.markupMinor())
            .isEqualTo(firstResult.totalSaleMinor());
        assertThat(firstResult.immutableBeforeAcceptance()).isTrue();
        assertThat(firstResult.assetOwnershipVerified()).isTrue();

        ProfitRateDisclosureJpaEntity persisted = disclosureRepository.findByCaseId(currentCaseId).orElseThrow();
        assertThat(persisted.getDisclosureId()).isEqualTo(firstResult.disclosureId());
        assertThat(persisted.getDisclosureDigest()).isEqualTo(firstResult.disclosureDigest());
        assertThat(persisted.getVersion()).isEqualTo(0L);
        assertThat(Arrays.stream(MurabahaFinancingCaseJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class))).isTrue();
        assertThat(Arrays.stream(ProfitRateDisclosureJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class))).isTrue();

        List<OutboxEventJpaEntity> caseEvents = outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && ("evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType())
                    || "evt.msf.murabaha.audit.v1".equals(e.getCeType())))
            .toList();
        assertThat(caseEvents.stream()
            .filter(e -> "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isEqualTo(1L);
        assertThat(caseEvents.stream()
            .filter(e -> "evt.msf.murabaha.audit.v1".equals(e.getCeType()))
            .count()).isEqualTo(1L);
        assertEventsConformToAsyncApi(caseEvents);
    }

    @Given("a malformed or out-of-policy request for {string}")
    public void aMalformedOrOutOfPolicyRequestFor(String cardId) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        currentCaseId = "CASE-" + cardId + "-BAD-" + suffix;
        currentMandateId = "MND-" + cardId + "-BAD-" + suffix;
        currentCustomerId = "CUST-" + cardId + "-BAD-" + suffix;

        saveMandate(currentMandateId, "AGENT-71", currentCustomerId);
        MurabahaFinancingCase missingOwnershipCase = MurabahaFinancingCase.rehydrate(
            currentCaseId,
            currentMandateId,
            currentCustomerId,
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
        expectedMarkupMinor = missingOwnershipCase.getMarkupMinor();
        expectedTotalSaleMinor = missingOwnershipCase.getTotalSaleMinor();
        caseRepository.save(missingOwnershipCase);
    }

    @When("the MSF domain validates the request")
    public void theMsfDomainValidatesTheRequest() {
        firstResult = null;
        replayResult = null;
        lastFailure = null;
        try {
            firstResult = journeyService.discloseProfitRate(
                "idem-bad-" + UUID.randomUUID().toString().substring(0, 8),
                UUID.randomUUID().toString(),
                null,
                currentCustomerId,
                currentCaseId
            );
        } catch (Throwable ex) {
            lastFailure = ex;
        }
    }

    @Then("it fails closed with an explicit error and zero state corruption")
    public void itFailsClosedWithAnExplicitErrorAndZeroStateCorruption() {
        assertThat(firstResult).isNull();
        assertThat(lastFailure).isInstanceOf(MurabahaStateConflictException.class);
        assertThat(disclosureRepository.findByCaseId(currentCaseId)).isEmpty();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isZero();
        MurabahaFinancingCase reloaded = caseRepository.findById(currentCaseId).orElseThrow();
        assertThat(reloaded.getMarkupMinor()).isEqualTo(expectedMarkupMinor);
        assertThat(reloaded.getTotalSaleMinor()).isEqualTo(expectedTotalSaleMinor);
    }

    @Given("a disclosed Murabaha contract for {string} with a recorded idempotency key")
    public void aDisclosedMurabahaContractWithARecordedIdempotencyKey(String cardId) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        currentCaseId = "CASE-" + cardId + "-A-" + suffix;
        secondCaseId = "CASE-" + cardId + "-B-" + suffix;
        currentMandateId = "MND-" + cardId + "-IDEM-" + suffix;
        currentCustomerId = "CUST-" + cardId + "-IDEM-" + suffix;
        recordedIdempotencyKey = "idem-shared-" + cardId + "-" + suffix;

        saveMandate(currentMandateId, "AGENT-71", currentCustomerId);
        caseRepository.save(createPreparedCaseWithOwnership(currentCaseId, currentMandateId, currentCustomerId));
        caseRepository.save(createPreparedCaseWithOwnership(secondCaseId, currentMandateId, currentCustomerId));

        firstResult = journeyService.discloseProfitRate(
            recordedIdempotencyKey,
            UUID.randomUUID().toString(),
            null,
            currentCustomerId,
            currentCaseId
        );
        assertThat(firstResult).isNotNull();
    }

    @When("the same idempotency key is reused for a different Murabaha case")
    public void theSameIdempotencyKeyIsReusedForADifferentMurabahaCase() {
        replayResult = null;
        lastFailure = null;
        try {
            replayResult = journeyService.discloseProfitRate(
                recordedIdempotencyKey,
                UUID.randomUUID().toString(),
                null,
                currentCustomerId,
                secondCaseId
            );
        } catch (Throwable ex) {
            lastFailure = ex;
        }
    }

    @Then("it fails closed with an idempotency conflict and zero state corruption")
    public void itFailsClosedWithAnIdempotencyConflictAndZeroStateCorruption() {
        assertThat(replayResult).isNull();
        assertThat(lastFailure).isInstanceOf(IdempotencyConflictException.class);
        assertThat(disclosureRepository.findByCaseId(secondCaseId)).isEmpty();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> secondCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isZero();
    }

    private void saveMandate(String mandateId, String agentId, String customerId) {
        mandateRepository.save(new AgentMandate(
            mandateId,
            agentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
    }

    private MurabahaFinancingCase createPreparedCaseWithOwnership(
        String caseId,
        String mandateId,
        String customerId
    ) {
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
            .as("All emitted MSF-71 outbox events must conform strictly to AsyncAPI 3.0")
            .isEmpty();
    }
}
