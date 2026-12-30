package com.masrufi.framework.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentReceiptJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentReceiptSpringDataRepository;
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
 * Executable Cucumber steps for 10_msf_40_murabaha_repayment_receipt_allocation.feature
 * wired directly to the live Spring Boot + PostgreSQL + Transactional Outbox stack.
 */
public class MurabahaRepaymentReceiptSteps {

    private final MurabahaJourneyService journeyService;
    private final AgentMandateRepositoryPort mandateRepository;
    private final MurabahaCaseRepositoryPort caseRepository;
    private final PaymentReceiptSpringDataRepository paymentReceiptRepository;
    private final OutboxEventSpringDataRepository outboxRepository;

    private String caseId;
    private String customerId;
    private String paymentId;
    private MurabahaJourneyService.RepaymentReceiptResult receiptResult;

    public MurabahaRepaymentReceiptSteps(
        MurabahaJourneyService journeyService,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        PaymentReceiptSpringDataRepository paymentReceiptRepository,
        OutboxEventSpringDataRepository outboxRepository
    ) {
        this.journeyService = journeyService;
        this.mandateRepository = mandateRepository;
        this.caseRepository = caseRepository;
        this.paymentReceiptRepository = paymentReceiptRepository;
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
        this.caseId = "CASE-BDD-MSF40-" + suffix;
        String mandateId = "MND-BDD-MSF40-" + suffix;
        this.customerId = "CUST-BDD-MSF40-" + suffix;

        long costMinor = toMinor(costPrice);
        long profitMinor = toMinor(profit);
        long totalSaleMinor = costMinor + profitMinor;

        mandateRepository.save(new AgentMandate(
            mandateId,
            "AGENT-BDD-40",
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
            "SUP-BDD-40",
            costMinor,
            profitMinor,
            costCurrency,
            installmentCount,
            "SB-MUR-2026.1",
            MurabahaCaseStatus.CONTRACT_SIGNED,
            List.of("Halal asset verified"),
            "ACQ-BDD-40",
            "SIGNER-BDD-40",
            "SIG-BDD-40",
            Instant.parse("2026-01-01T10:00:00Z"),
            true,
            List.of(),
            0L
        );
        financingCase.generateSchedule(LocalDate.of(2026, 2, 1));
        caseRepository.save(financingCase);
    }

    @Given("instalment {int} has been paid")
    public void installmentHasBeenPaid(int installmentNumber) {
        MurabahaFinancingCase loaded = caseRepository.findById(caseId).orElseThrow();
        loaded.payInstallment(installmentNumber, 0, Instant.parse("2026-02-01T12:00:00Z"));
        caseRepository.save(loaded);
        this.paymentId = "pay-bdd-msf40-" + installmentNumber;
    }

    @When("a repayment receipt is generated for instalment {int}")
    public void repaymentReceiptIsGenerated(int installmentNumber) {
        this.receiptResult = journeyService.generateRepaymentReceipt(
            "idem-bdd-msf40-" + UUID.randomUUID(),
            UUID.randomUUID().toString(),
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            customerId,
            caseId,
            installmentNumber,
            paymentId
        );
    }

    @Then("the receipt itemizes principal allocation of {bigdecimal} {word} and profit allocation of {bigdecimal} {word}")
    public void receiptItemizesPrincipalAndProfit(
        BigDecimal expectedPrincipal,
        String principalCurrency,
        BigDecimal expectedProfit,
        String profitCurrency
    ) {
        assertThat(principalCurrency).isEqualTo(profitCurrency);
        assertThat(receiptResult.principalAllocatedMinor()).isEqualTo(toMinor(expectedPrincipal));
        assertThat(receiptResult.profitAllocatedMinor()).isEqualTo(toMinor(expectedProfit));
        assertThat(receiptResult.currency()).isEqualTo(principalCurrency);
    }

    @Then("principal plus profit equals the paid instalment amount of {bigdecimal} {word} with zero interest")
    public void principalPlusProfitEqualsPaidWithZeroInterest(BigDecimal expectedTotal, String currency) {
        long expectedMinor = toMinor(expectedTotal);
        assertThat(receiptResult.totalPaidMinor()).isEqualTo(expectedMinor);
        assertThat(receiptResult.principalAllocatedMinor() + receiptResult.profitAllocatedMinor())
            .isEqualTo(expectedMinor);
        assertThat(receiptResult.interestAccruedMinor()).isEqualTo(0L);
        assertThat(receiptResult.currency()).isEqualTo(currency);
    }

    @Then("optimistic locking @Version is enforced on MurabahaCase and PaymentReceipt entities")
    public void optimisticLockingVersionIsEnforced() {
        assertThat(Arrays.stream(MurabahaFinancingCaseJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class))).isTrue();
        assertThat(Arrays.stream(PaymentReceiptJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class))).isTrue();
        PaymentReceiptJpaEntity persisted = paymentReceiptRepository
            .findByCaseIdAndInstallmentNumber(caseId, receiptResult.installmentNumber())
            .orElseThrow();
        assertThat(persisted.getReceiptId()).isEqualTo(receiptResult.receiptId());
        assertThat(persisted.getVersion()).isGreaterThanOrEqualTo(0L);
    }

    @Then("outbox event {string} is emitted atomically with the receipt breakdown details")
    public void outboxEventEmittedAtomically(String expectedEventType) throws Exception {
        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey()) && expectedEventType.equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(1);
        OutboxEventJpaEntity evt = events.get(0);
        assertThat(evt.getPayloadJson())
            .contains(receiptResult.receiptId())
            .contains(String.valueOf(receiptResult.principalAllocatedMinor()))
            .contains(String.valueOf(receiptResult.profitAllocatedMinor()));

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
