package com.masrufi.framework.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureSpringDataRepository;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Executable Cucumber step definitions for MSF-54 profit-rate disclosure and Sharia compliance gate.
 */
public class Msf54ProfitRateDisclosureSteps {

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

    private String currentCaseId;
    private String currentCustomerId;
    private MurabahaJourneyService.ProfitRateDisclosureResult lastResult;
    private Throwable lastFailure;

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
        currentCustomerId = "CUST-" + cardId + "-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-" + cardId,
            currentCustomerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            Instant.now().plusSeconds(3600)
        ));

        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            currentCaseId,
            mandateId,
            currentCustomerId,
            "VEHICLE",
            "Electric SUV",
            "SUP-54",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-02-01T08:00:00Z"));
        financingCase.recordFinancierAssetOwnership(true, "ACQ-54", "OWN-54", Instant.parse("2026-02-01T09:00:00Z"));
        financingCase.prepareContract("ACQ-54");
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
    public void theOperationCompletesAtomicallyAndRecordsAnAuditableOutcome() {
        assertThat(lastFailure).isNull();
        assertThat(lastResult).isNotNull();
        assertThat(lastResult.costPriceMinor() + lastResult.markupMinor())
            .isEqualTo(lastResult.totalSaleMinor());
        assertThat(lastResult.immutableBeforeAcceptance()).isTrue();
        assertThat(disclosureRepository.findByCaseId(currentCaseId)).isPresent();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isEqualTo(1L);
    }

    @Given("a malformed or out-of-policy request for {string}")
    public void aMalformedOrOutOfPolicyRequestFor(String cardId) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        currentCaseId = "CASE-" + cardId + "-BAD-" + suffix;
        String mandateId = "MND-" + cardId + "-BAD-" + suffix;
        currentCustomerId = "CUST-" + cardId + "-BAD-" + suffix;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-" + cardId,
            currentCustomerId,
            Set.of("msf:murabaha:request"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            Instant.now().plusSeconds(3600)
        ));

        MurabahaFinancingCase missingOwnershipCase = MurabahaFinancingCase.rehydrate(
            currentCaseId,
            mandateId,
            currentCustomerId,
            "VEHICLE",
            "Sedan",
            "SUP-54",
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

    @Then("it fails closed with an explicit error and zero state corruption")
    public void itFailsClosedWithAnExplicitErrorAndZeroStateCorruption() {
        assertThat(lastResult).isNull();
        assertThat(lastFailure).isInstanceOf(MurabahaStateConflictException.class);
        assertThat(disclosureRepository.findByCaseId(currentCaseId)).isEmpty();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.profit-rate-disclosed.v1".equals(e.getCeType()))
            .count()).isZero();
    }
}
