package com.masrufi.framework.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.acceptance.msf42.Msf42StandaloneSteps;
import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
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
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Executable Cucumber step definitions for MSF-42 profit-rate disclosure and Sharia compliance gate,
 * wired directly to the live Testcontainers PostgreSQL + Kafka + Transactional Outbox stack.
 */
public class Msf42ProfitRateDisclosureSteps {

    private final MurabahaJourneyService journeyService;
    private final AgentMandateRepositoryPort mandateRepository;
    private final MurabahaCaseRepositoryPort caseRepository;
    private final ShariaBoardRuleCatalog ruleCatalog;
    private final ProfitRateDisclosureSpringDataRepository disclosureRepository;
    private final OutboxEventSpringDataRepository outboxRepository;

    private String currentCaseId;
    private String currentMandateId;
    private String currentCustomerId;
    private long expectedMarkupMinor;
    private long expectedTotalSaleMinor;
    private MurabahaJourneyService.ProfitRateDisclosureResult lastResult;
    private Throwable lastFailure;

    public Msf42ProfitRateDisclosureSteps(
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

        Msf42StandaloneSteps.saveMandate(mandateRepository, currentMandateId, "AGENT-1", currentCustomerId);
        MurabahaFinancingCase financingCase = Msf42StandaloneSteps.createPreparedCaseWithOwnership(
            ruleCatalog,
            currentCaseId,
            currentMandateId,
            currentCustomerId
        );
        expectedMarkupMinor = financingCase.getMarkupMinor();
        expectedTotalSaleMinor = financingCase.getTotalSaleMinor();
        caseRepository.save(financingCase);

        lastFailure = null;
        lastResult = journeyService.discloseProfitRate(
            "idem-" + cardId + "-" + suffix,
            UUID.randomUUID().toString(),
            null,
            currentCustomerId,
            currentCaseId
        );
    }

    @Then("the operation completes atomically and records an auditable outcome")
    public void theOperationCompletesAtomicallyAndRecordsAnAuditableOutcome() throws IOException {
        assertThat(lastFailure).isNull();
        assertThat(lastResult).isNotNull();
        assertThat(lastResult.costPriceMinor() + lastResult.markupMinor())
            .isEqualTo(lastResult.totalSaleMinor());
        assertThat(lastResult.immutableBeforeAcceptance()).isTrue();
        assertThat(lastResult.assetOwnershipVerified()).isTrue();

        ProfitRateDisclosureJpaEntity persisted = disclosureRepository.findByCaseId(currentCaseId).orElseThrow();
        assertThat(persisted.getDisclosureId()).isEqualTo(lastResult.disclosureId());
        assertThat(persisted.getDisclosureDigest()).isEqualTo(lastResult.disclosureDigest());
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
        Msf42StandaloneSteps.assertEventsConformToAsyncApi(caseEvents);
    }

    @Given("a malformed or out-of-policy request for {string}")
    public void aMalformedOrOutOfPolicyRequestFor(String cardId) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        currentCaseId = "CASE-" + cardId + "-BAD-" + suffix;
        currentMandateId = "MND-" + cardId + "-BAD-" + suffix;
        currentCustomerId = "CUST-" + cardId + "-BAD-" + suffix;

        Msf42StandaloneSteps.saveMandate(mandateRepository, currentMandateId, "AGENT-1", currentCustomerId);
        MurabahaFinancingCase missingOwnershipCase = Msf42StandaloneSteps.createMissingOwnershipCase(
            currentCaseId,
            currentMandateId,
            currentCustomerId
        );
        expectedMarkupMinor = missingOwnershipCase.getMarkupMinor();
        expectedTotalSaleMinor = missingOwnershipCase.getTotalSaleMinor();
        caseRepository.save(missingOwnershipCase);
    }

    @When("the MSF domain validates the request")
    public void theMsfDomainValidatesTheRequest() {
        lastResult = null;
        lastFailure = null;
        try {
            lastResult = journeyService.discloseProfitRate(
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

    @Given("a signed Murabaha contract for {string}")
    public void aSignedMurabahaContractFor(String cardId) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        currentCaseId = "CASE-" + cardId + "-SIGNED-" + suffix;
        currentMandateId = "MND-" + cardId + "-SIGNED-" + suffix;
        currentCustomerId = "CUST-" + cardId + "-SIGNED-" + suffix;

        Msf42StandaloneSteps.saveMandate(mandateRepository, currentMandateId, "AGENT-1", currentCustomerId);
        MurabahaFinancingCase signedCase = Msf42StandaloneSteps.createSignedCase(
            ruleCatalog,
            currentCaseId,
            currentMandateId,
            currentCustomerId
        );
        expectedMarkupMinor = signedCase.getMarkupMinor();
        expectedTotalSaleMinor = signedCase.getTotalSaleMinor();
        caseRepository.save(signedCase);
    }

    @When("a post-acceptance profit-rate disclosure or markup mutation is attempted")
    public void aPostAcceptanceProfitRateDisclosureOrMarkupMutationIsAttempted() {
        lastResult = null;
        lastFailure = null;
        try {
            journeyService.amendMarkup(
                "idem-post-amend-" + UUID.randomUUID().toString().substring(0, 8),
                UUID.randomUUID().toString(),
                null,
                "AGENT-1",
                currentCaseId,
                currentMandateId,
                expectedMarkupMinor + 100_000L
            );
        } catch (Throwable amendFailure) {
            assertThat(amendFailure).isInstanceOf(MurabahaStateConflictException.class);
        }
        try {
            lastResult = journeyService.discloseProfitRate(
                "idem-post-disc-" + UUID.randomUUID().toString().substring(0, 8),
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
        assertThat(lastResult).isNull();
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
}
