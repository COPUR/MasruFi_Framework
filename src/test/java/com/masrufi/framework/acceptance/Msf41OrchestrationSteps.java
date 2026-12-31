package com.masrufi.framework.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.audit.SecurityAuditLogRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationCommand;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationRepositoryPort;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationService;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationView;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestrationStatus;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Live Spring + PostgreSQL Cucumber step definitions for features/backlog/msf_41.feature.
 */
public class Msf41OrchestrationSteps {

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final MurabahaJourneyService murabahaJourneyService;
    private final ShariaProductOrchestrationService orchestrationService;
    private final ShariaProductOrchestrationRepositoryPort orchestrationRepository;
    private final SecurityAuditLogRepositoryPort auditLogRepository;
    private final OutboxPublishPort outboxPublisher;

    private String ruleVersion;
    private String customerId;
    private String mandateId;
    private ShariaProductOrchestrationView initiatedView;
    private ShariaProductOrchestrationView bookedView;
    private ShariaProductOrchestrationView settledView;
    private ShariaProductOrchestrationView replayedInitiatedView;
    private ShariaProductOrchestrationView firstReversedView;
    private ShariaProductOrchestrationView secondReversedView;
    private final List<Throwable> capturedComplianceFailures = new ArrayList<>();

    public Msf41OrchestrationSteps(
        MurabahaJourneyService murabahaJourneyService,
        ShariaProductOrchestrationService orchestrationService,
        ShariaProductOrchestrationRepositoryPort orchestrationRepository,
        SecurityAuditLogRepositoryPort auditLogRepository,
        OutboxPublishPort outboxPublisher
    ) {
        this.murabahaJourneyService = Objects.requireNonNull(murabahaJourneyService);
        this.orchestrationService = Objects.requireNonNull(orchestrationService);
        this.orchestrationRepository = Objects.requireNonNull(orchestrationRepository);
        this.auditLogRepository = Objects.requireNonNull(auditLogRepository);
        this.outboxPublisher = Objects.requireNonNull(outboxPublisher);
    }

    @Given("an approved Sharia board rule version {string} and an active MSF mandate")
    public void approvedRuleVersionAndActiveMandate(String version) {
        this.ruleVersion = version;
        this.customerId = "cust-bdd41-" + UUID.randomUUID().toString().substring(0, 8);
        this.capturedComplianceFailures.clear();
        AgentMandate mandate = murabahaJourneyService.createMandate(
            "bdd41-mnd-" + UUID.randomUUID(),
            "agent-bdd-41",
            "agent-bdd-41",
            customerId,
            Set.of("msf:orchestration:initiate", "msf:murabaha:request"),
            1_000_000L,
            2_000_000L,
            "AED",
            Set.of("EQUIPMENT", "COMMODITY", "REAL_ESTATE", "VEHICLE"),
            Instant.now().plusSeconds(86_400)
        );
        this.mandateId = mandate.getMandateId();
    }

    @When("an MSF agent initiates a Sharia-compliant {string} product orchestration for {string} with principal {long} and profit {long} {string}")
    public void initiateShariaCompliantOrchestration(
        String contractType,
        String assetCategory,
        long principalMinor,
        long profitMinor,
        String currency
    ) {
        ShariaProductOrchestrationCommand cmd = new ShariaProductOrchestrationCommand(
            contractType,
            customerId,
            mandateId,
            assetCategory,
            "Certified " + contractType + " " + assetCategory,
            principalMinor,
            profitMinor,
            currency,
            ruleVersion,
            true,
            true
        );
        this.initiatedView = orchestrationService.initiateAndScreen(
            "bdd41-init-" + UUID.randomUUID(),
            UUID.randomUUID().toString(),
            TRACEPARENT,
            "agent-bdd-41",
            cmd
        );
    }

    @When("the orchestration is booked and then settled with unique idempotency keys")
    public void bookAndSettleOrchestration() {
        this.bookedView = orchestrationService.bookOrchestration(
            "bdd41-book-" + UUID.randomUUID(),
            UUID.randomUUID().toString(),
            TRACEPARENT,
            "agent-bdd-41",
            initiatedView.orchestrationId()
        );
        this.settledView = orchestrationService.settleOrchestration(
            "bdd41-settle-" + UUID.randomUUID(),
            UUID.randomUUID().toString(),
            TRACEPARENT,
            "agent-bdd-41",
            initiatedView.orchestrationId()
        );
    }

    @Then("the orchestration transitions through SCREENED_COMPLIANT, BOOKED, and SETTLED with CloudEvents outbox trails")
    public void verifyLifecycleTransitionsAndOutbox() {
        assertThat(initiatedView.status()).isEqualTo(ShariaProductOrchestrationStatus.SCREENED_COMPLIANT);
        assertThat(bookedView.status()).isEqualTo(ShariaProductOrchestrationStatus.BOOKED);
        assertThat(settledView.status()).isEqualTo(ShariaProductOrchestrationStatus.SETTLED);
        assertThat(orchestrationService.getOrchestration(initiatedView.orchestrationId()).status())
            .isEqualTo(ShariaProductOrchestrationStatus.SETTLED);

        List<String> ceTypes = outboxPublisher.findByCaseId(initiatedView.orchestrationId()).stream()
            .map(MurabahaOutboxEvent::ceType)
            .toList();
        assertThat(ceTypes).contains(
            ShariaProductOrchestrationService.EVENT_ORCHESTRATION_INITIATED,
            ShariaProductOrchestrationService.EVENT_ORCHESTRATION_BOOKED,
            ShariaProductOrchestrationService.EVENT_ORCHESTRATION_SETTLED
        );
    }

    @When("an MSF agent initiates a {string} orchestration with non-zero profit {long} {string} or prohibited asset {string} or draft rule {string}")
    public void initiateInvalidOrNonCompliantOrchestrations(
        String contractType,
        long profitMinor,
        String currency,
        String prohibitedAsset,
        String draftRuleVersion
    ) {
        List<ShariaProductOrchestrationCommand> invalidCommands = List.of(
            new ShariaProductOrchestrationCommand(
                contractType, customerId, mandateId, "EQUIPMENT", "Non-compliant benevolent loan",
                100_000L, profitMinor, currency, ruleVersion, true, true
            ),
            new ShariaProductOrchestrationCommand(
                "MURABAHA", customerId, mandateId, "EQUIPMENT", prohibitedAsset + " terminal",
                100_000L, 5_000L, currency, ruleVersion, true, true
            ),
            new ShariaProductOrchestrationCommand(
                "MURABAHA", customerId, mandateId, "COMMODITY", "Copper Ingots",
                100_000L, 5_000L, currency, draftRuleVersion, true, true
            )
        );
        for (ShariaProductOrchestrationCommand cmd : invalidCommands) {
            try {
                orchestrationService.initiateAndScreen(
                    "bdd41-fail-" + UUID.randomUUID(),
                    UUID.randomUUID().toString(),
                    TRACEPARENT,
                    "agent-bdd-41",
                    cmd
                );
            } catch (ShariaComplianceException ex) {
                capturedComplianceFailures.add(ex);
            }
        }
    }

    @Then("the orchestration is rejected with a Sharia compliance error, zero orchestration rows are stored, and a durable DENIED audit record is persisted")
    public void verifyFailClosedAndDurableDeniedAudit() {
        assertThat(capturedComplianceFailures).hasSize(3);
        assertThat(orchestrationRepository.findByCustomerId(customerId)).isEmpty();
        long deniedAuditCount = auditLogRepository.findByEntityId(mandateId).stream()
            .filter(r -> AuditService.OUTCOME_DENIED.equals(r.outcome()))
            .count();
        assertThat(deniedAuditCount).isGreaterThanOrEqualTo(3L);
    }

    @When("the same orchestration initiation and subsequent reversal run twice with identical idempotency keys")
    public void runIdempotentInitiationAndReversalTwice() {
        ShariaProductOrchestrationCommand cmd = new ShariaProductOrchestrationCommand(
            "SALAM",
            customerId,
            mandateId,
            "COMMODITY",
            "Certified Agricultural Harvest",
            150_000L,
            10_000L,
            "AED",
            ruleVersion,
            true,
            true
        );
        String initIdemKey = "bdd41-idemp-init-" + UUID.randomUUID();
        this.initiatedView = orchestrationService.initiateAndScreen(
            initIdemKey, UUID.randomUUID().toString(), TRACEPARENT, "agent-bdd-41", cmd
        );
        this.replayedInitiatedView = orchestrationService.initiateAndScreen(
            initIdemKey, UUID.randomUUID().toString(), TRACEPARENT, "agent-bdd-41", cmd
        );

        orchestrationService.bookOrchestration(
            "bdd41-idemp-book-" + UUID.randomUUID(),
            UUID.randomUUID().toString(),
            TRACEPARENT,
            "agent-bdd-41",
            initiatedView.orchestrationId()
        );

        String reverseIdemKey = "bdd41-idemp-rev-" + UUID.randomUUID();
        this.firstReversedView = orchestrationService.reverseOrchestration(
            reverseIdemKey, UUID.randomUUID().toString(), TRACEPARENT, "human-signer-01",
            initiatedView.orchestrationId(), "Idempotent compensation test"
        );
        this.secondReversedView = orchestrationService.reverseOrchestration(
            reverseIdemKey, UUID.randomUUID().toString(), TRACEPARENT, "human-signer-01",
            initiatedView.orchestrationId(), "Idempotent compensation test"
        );
    }

    @Then("the same orchestration identifier and REVERSED state are returned without duplicate records or outbox events")
    public void verifyIdempotentReplayAndReversal() {
        assertThat(replayedInitiatedView.orchestrationId()).isEqualTo(initiatedView.orchestrationId());
        assertThat(firstReversedView.status()).isEqualTo(ShariaProductOrchestrationStatus.REVERSED);
        assertThat(secondReversedView.status()).isEqualTo(ShariaProductOrchestrationStatus.REVERSED);
        assertThat(secondReversedView.reversedAt()).isEqualTo(firstReversedView.reversedAt());
        assertThat(orchestrationRepository.findByCustomerId(customerId)).hasSize(1);

        List<MurabahaOutboxEvent> events = outboxPublisher.findByCaseId(initiatedView.orchestrationId());
        long initiatedEventCount = events.stream()
            .filter(e -> ShariaProductOrchestrationService.EVENT_ORCHESTRATION_INITIATED.equals(e.ceType()))
            .count();
        long reversedEventCount = events.stream()
            .filter(e -> ShariaProductOrchestrationService.EVENT_ORCHESTRATION_REVERSED.equals(e.ceType()))
            .count();
        assertThat(initiatedEventCount).isEqualTo(1L);
        assertThat(reversedEventCount).isEqualTo(1L);
    }
}
