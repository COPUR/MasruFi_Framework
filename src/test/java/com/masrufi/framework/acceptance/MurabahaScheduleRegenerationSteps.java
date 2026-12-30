package com.masrufi.framework.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaInstallment;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentScheduleJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentScheduleSpringDataRepository;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Executable Cucumber steps for 09_msf_39_murabaha_schedule_regeneration_outbox.feature
 * wired directly to the live Spring Boot + PostgreSQL + Transactional Outbox stack.
 */
public class MurabahaScheduleRegenerationSteps {

    private final MurabahaJourneyService journeyService;
    private final AgentMandateRepositoryPort mandateRepository;
    private final MurabahaCaseRepositoryPort caseRepository;
    private final PaymentScheduleSpringDataRepository paymentScheduleRepository;
    private final OutboxEventSpringDataRepository outboxRepository;

    private String caseId;
    private String customerId;
    private MurabahaJourneyService.ScheduleRegenerationResult regenerationResult;

    public MurabahaScheduleRegenerationSteps(
        MurabahaJourneyService journeyService,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        PaymentScheduleSpringDataRepository paymentScheduleRepository,
        OutboxEventSpringDataRepository outboxRepository
    ) {
        this.journeyService = journeyService;
        this.mandateRepository = mandateRepository;
        this.caseRepository = caseRepository;
        this.paymentScheduleRepository = paymentScheduleRepository;
        this.outboxRepository = outboxRepository;
    }

    @Given("a signed Murabaha case with cost price {bigdecimal} {word}, contracted profit {bigdecimal} {word}, and {int} monthly instalments")
    public void signedMurabahaCaseExists(
        BigDecimal costPrice,
        String costCurrency,
        BigDecimal profit,
        String profitCurrency,
        int installmentCount
    ) {
        assertThat(costCurrency).isEqualTo(profitCurrency);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        this.caseId = "CASE-BDD-MSF39-" + suffix;
        String mandateId = "MND-BDD-MSF39-" + suffix;
        this.customerId = "CUST-BDD-MSF39-" + suffix;

        long costMinor = toMinor(costPrice);
        long profitMinor = toMinor(profit);
        long totalSaleMinor = costMinor + profitMinor;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-BDD-1",
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            totalSaleMinor * 2,
            totalSaleMinor * 4,
            costCurrency,
            Set.of("VEHICLE"),
            Instant.now().plusSeconds(3600)
        ));

        MurabahaFinancingCase financingCase = MurabahaFinancingCase.rehydrate(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Commercial Sedan",
            "SUP-BDD-1",
            costMinor,
            profitMinor,
            costCurrency,
            installmentCount,
            "SB-MUR-2026.1",
            MurabahaCaseStatus.CONTRACT_SIGNED,
            List.of("Halal asset verified"),
            "ACQ-BDD-1",
            "SIGNER-BDD-1",
            "SIG-BDD-1",
            Instant.parse("2026-01-01T10:00:00Z"),
            true,
            List.of(),
            0L
        );
        financingCase.generateSchedule(LocalDate.of(2026, 2, 1));
        caseRepository.save(financingCase);
    }

    @When("a partial payment of {bigdecimal} {word} is applied to instalment {int}")
    public void partialPaymentIsApplied(BigDecimal partialAmount, String currency, int installmentNumber) {
        this.regenerationResult = journeyService.regenerateScheduleAfterPartialPayment(
            "idem-bdd-msf39-" + UUID.randomUUID(),
            UUID.randomUUID().toString(),
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            customerId,
            caseId,
            installmentNumber,
            toMinor(partialAmount)
        );
        assertThat(regenerationResult.currency()).isEqualTo(currency);
    }

    @Then("instalment {int} is marked {string} with paid amount {bigdecimal} {word}")
    public void installmentMarkedWithPaidAmount(int installmentNumber, String expectedStatus, BigDecimal expectedPaid, String currency) {
        MurabahaInstallment inst = regenerationResult.regeneratedSchedule().get(installmentNumber - 1);
        assertThat(inst.status()).isEqualTo(expectedStatus);
        assertThat(inst.amountMinor()).isEqualTo(toMinor(expectedPaid));
        assertThat(inst.currency()).isEqualTo(currency);
    }

    @Then("the remaining {int} monthly instalments are recalculated to sum to {bigdecimal} {word}")
    public void remainingInstallmentsSumTo(int expectedRemainingCount, BigDecimal expectedRemainingSum, String currency) {
        List<MurabahaInstallment> remaining = regenerationResult.regeneratedSchedule().stream()
            .filter(i -> "DUE".equalsIgnoreCase(i.status()))
            .toList();
        assertThat(remaining).hasSize(expectedRemainingCount);
        assertThat(remaining.stream().mapToLong(MurabahaInstallment::amountMinor).sum())
            .isEqualTo(toMinor(expectedRemainingSum));
        assertThat(regenerationResult.outstandingBalanceMinor()).isEqualTo(toMinor(expectedRemainingSum));
        assertThat(regenerationResult.currency()).isEqualTo(currency);
    }

    @Then("the total contracted profit remains unchanged at {bigdecimal} {word}")
    public void totalContractedProfitRemainsUnchanged(BigDecimal expectedProfit, String currency) {
        long expectedProfitMinor = toMinor(expectedProfit);
        assertThat(regenerationResult.totalContractedProfitMinor()).isEqualTo(expectedProfitMinor);
        MurabahaFinancingCase reloaded = caseRepository.findById(caseId).orElseThrow();
        assertThat(reloaded.getMarkupMinor()).isEqualTo(expectedProfitMinor);
        assertThat(reloaded.getCurrency()).isEqualTo(currency);
    }

    @Then("optimistic locking @Version is enforced on MurabahaCase and PaymentSchedule entities")
    public void optimisticLockingVersionIsEnforced() {
        assertThat(Arrays.stream(MurabahaFinancingCaseJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class))).isTrue();
        assertThat(Arrays.stream(PaymentScheduleJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class))).isTrue();
        PaymentScheduleJpaEntity persisted = paymentScheduleRepository.findByCaseId(caseId).orElseThrow();
        assertThat(persisted.getVersion()).isGreaterThanOrEqualTo(0L);
        assertThat(persisted.getOutstandingBalanceMinor()).isEqualTo(regenerationResult.outstandingBalanceMinor());
    }

    @Then("outbox event {string} is emitted atomically with the updated schedule state")
    public void outboxEventEmittedAtomically(String expectedEventType) throws Exception {
        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey()) && expectedEventType.equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(1);
        OutboxEventJpaEntity evt = events.get(0);
        assertThat(evt.getPayloadJson()).contains(String.valueOf(regenerationResult.outstandingBalanceMinor()));
        assertThat(evt.getPayloadJson()).contains(String.valueOf(regenerationResult.totalContractedProfitMinor()));

        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator();
        List<String> schemaErrors = validator.validateAsyncApiEvents(
            Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml"),
            List.of(new MurabahaContractCompatibilityValidator.EventEnvelope(
                evt.getTopic(),
                evt.getCeId(),
                evt.getCeType(),
                evt.getCeSpecVersion(),
                evt.getCeSource(),
                evt.getCeTime().toString(),
                evt.getTraceparent(),
                evt.getMandateId(),
                evt.getPayloadJson()
            ))
        );
        assertThat(schemaErrors).isEmpty();
    }

    private static long toMinor(BigDecimal amount) {
        return amount.movePointRight(2).longValueExact();
    }
}
