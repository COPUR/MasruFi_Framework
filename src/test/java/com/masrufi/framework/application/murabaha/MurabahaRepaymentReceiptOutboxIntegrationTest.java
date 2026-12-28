package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentReceiptJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentReceiptSpringDataRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class MurabahaRepaymentReceiptOutboxIntegrationTest {

    @Autowired
    private MurabahaJourneyService journeyService;

    @Autowired
    private AgentMandateRepositoryPort mandateRepository;

    @Autowired
    private MurabahaCaseRepositoryPort caseRepository;

    @Autowired
    private PaymentReceiptSpringDataRepository paymentReceiptRepository;

    @Autowired
    private OutboxEventSpringDataRepository outboxRepository;

    @Test
    void receiptGenerationPersistsBreakdownWithOptimisticLockingAndEmitsOutboxEventAtomically() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF40-" + suffix;
        String mandateId = "MND-MSF40-" + suffix;
        String customerId = "CUST-MSF40-" + suffix;

        AgentMandate mandate = new AgentMandate(
            mandateId,
            "AGENT-1",
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            Instant.now().plusSeconds(3600)
        );
        mandateRepository.save(mandate);

        MurabahaFinancingCase financingCase = MurabahaFinancingCase.rehydrate(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Sedan",
            "SUP-1",
            10_000_000L,
            800_000L,
            "AED",
            4,
            "SHARIA-2026-V1",
            MurabahaCaseStatus.CONTRACT_SIGNED,
            List.of("Halal asset"),
            "ACQ-1",
            "SIGNER-1",
            "SIG-1",
            Instant.parse("2026-01-01T10:00:00Z"),
            true,
            List.of(),
            0L
        );
        financingCase.generateSchedule(LocalDate.of(2026, 2, 1));
        financingCase.payInstallment(1, 0, Instant.parse("2026-02-01T12:00:00Z"));
        caseRepository.save(financingCase);

        MurabahaJourneyService.RepaymentReceiptResult result =
            journeyService.generateRepaymentReceipt(
                "idem-msf40-" + suffix,
                UUID.randomUUID().toString(),
                null,
                customerId,
                caseId,
                1,
                "pay-msf40-" + suffix
            );

        assertThat(result.totalPaidMinor()).isEqualTo(2_700_000L);
        assertThat(result.principalAllocatedMinor()).isEqualTo(2_500_000L);
        assertThat(result.profitAllocatedMinor()).isEqualTo(200_000L);
        assertThat(result.interestAccruedMinor()).isEqualTo(0L);

        PaymentReceiptJpaEntity persistedReceipt = paymentReceiptRepository
            .findByCaseIdAndInstallmentNumber(caseId, 1)
            .orElseThrow();
        assertThat(persistedReceipt.getPrincipalAllocatedMinor()).isEqualTo(2_500_000L);
        assertThat(persistedReceipt.getProfitAllocatedMinor()).isEqualTo(200_000L);
        assertThat(persistedReceipt.getVersion()).isGreaterThanOrEqualTo(0L);

        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.receipt-generated.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getPayloadJson()).contains("2500000").contains("200000");
    }
}
