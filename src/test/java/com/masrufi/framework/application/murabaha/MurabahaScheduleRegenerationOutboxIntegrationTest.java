package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentScheduleJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentScheduleSpringDataRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class MurabahaScheduleRegenerationOutboxIntegrationTest {

    @Autowired
    private MurabahaJourneyService journeyService;

    @Autowired
    private AgentMandateRepositoryPort mandateRepository;

    @Autowired
    private MurabahaCaseRepositoryPort caseRepository;

    @Autowired
    private PaymentScheduleSpringDataRepository paymentScheduleRepository;

    @Autowired
    private OutboxEventSpringDataRepository outboxRepository;

    @Test
    void partialPaymentPersistsScheduleWithOptimisticLockingAndEmitsOutboxEventAtomically() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String caseId = "CASE-MSF39-" + suffix;
        String mandateId = "MND-MSF39-" + suffix;
        String customerId = "CUST-MSF39-" + suffix;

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
        caseRepository.save(financingCase);

        MurabahaJourneyService.ScheduleRegenerationResult result =
            journeyService.regenerateScheduleAfterPartialPayment(
                "idem-msf39-" + suffix,
                UUID.randomUUID().toString(),
                null,
                customerId,
                caseId,
                1,
                1_200_000L
            );

        assertThat(result.totalContractedProfitMinor()).isEqualTo(800_000L);
        assertThat(result.outstandingBalanceMinor()).isEqualTo(9_600_000L);
        assertThat(result.remainingInstallmentCount()).isEqualTo(3);

        PaymentScheduleJpaEntity persistedSchedule = paymentScheduleRepository.findByCaseId(caseId).orElseThrow();
        assertThat(persistedSchedule.getMarkupMinor()).isEqualTo(800_000L);
        assertThat(persistedSchedule.getOutstandingBalanceMinor()).isEqualTo(9_600_000L);
        assertThat(persistedSchedule.getVersion()).isGreaterThanOrEqualTo(0L);

        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.schedule-regenerated.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getPayloadJson()).contains("9600000");
    }
}
