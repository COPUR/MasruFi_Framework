package com.masrufi.framework.acceptance.msf43;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.infrastructure.persistence.murabaha.AssetOwnershipReceiptSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Executable Cucumber step definitions for MSF-43 pre-sale asset ownership verification and Sharia audit log.
 */
public class Msf43StandaloneSteps {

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

    private String currentCaseId;
    private String currentAgentId;
    private MurabahaJourneyService.AssetOwnershipVerificationResult lastResult;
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
            Instant.now().plusSeconds(3600)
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
    public void theOperationCompletesAtomicallyAndRecordsAnAuditableOutcome() {
        assertThat(lastFailure).isNull();
        assertThat(lastResult).isNotNull();
        assertThat(lastResult.verified()).isTrue();
        assertThat(receiptRepository.findByCaseId(currentCaseId)).isPresent();
        assertThat(caseRepository.findById(currentCaseId).orElseThrow().isFinancierAssetOwned()).isTrue();
        assertThat(outboxRepository.findAll().stream()
            .filter(e -> currentCaseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.asset-ownership-verified.v1".equals(e.getCeType()))
            .count()).isEqualTo(1L);
    }

    @Given("a malformed or out-of-policy request for {string}")
    public void aMalformedOrOutOfPolicyRequestFor(String cardId) {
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
            Instant.now().plusSeconds(3600)
        ));

        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            currentCaseId,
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
}
