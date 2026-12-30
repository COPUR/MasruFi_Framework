package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentScheduleJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentScheduleSpringDataRepository;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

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
    void partialPaymentPersistsScheduleWithOptimisticLockingAndEmitsOutboxEventAtomically() throws Exception {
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

        String idemKey1 = "idem-msf39-" + suffix;
        MurabahaJourneyService.ScheduleRegenerationResult result =
            journeyService.regenerateScheduleAfterPartialPayment(
                idemKey1,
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

        // Idempotent retry returns cached outcome without emitting a duplicate outbox event
        MurabahaJourneyService.ScheduleRegenerationResult retry =
            journeyService.regenerateScheduleAfterPartialPayment(
                idemKey1,
                UUID.randomUUID().toString(),
                null,
                customerId,
                caseId,
                1,
                1_200_000L
            );
        assertThat(retry.outstandingBalanceMinor()).isEqualTo(9_600_000L);

        PaymentScheduleJpaEntity persistedSchedule = paymentScheduleRepository.findByCaseId(caseId).orElseThrow();
        assertThat(persistedSchedule.getScheduleId()).isEqualTo("sched-" + caseId);
        assertThat(persistedSchedule.getCaseId()).isEqualTo(caseId);
        assertThat(persistedSchedule.getTotalSaleMinor()).isEqualTo(10_800_000L);
        assertThat(persistedSchedule.getMarkupMinor()).isEqualTo(800_000L);
        assertThat(persistedSchedule.getOutstandingBalanceMinor()).isEqualTo(9_600_000L);
        assertThat(persistedSchedule.getInstallmentsJson()).contains("PARTIALLY_PAID");
        assertThat(persistedSchedule.getUpdatedAt()).isNotNull();
        long versionAfterFirst = persistedSchedule.getVersion();
        assertThat(versionAfterFirst).isEqualTo(0L);

        // Second partial payment updates existing schedule row and bumps @Version
        MurabahaJourneyService.ScheduleRegenerationResult secondResult =
            journeyService.regenerateScheduleAfterPartialPayment(
                "idem-msf39-second-" + suffix,
                UUID.randomUUID().toString(),
                null,
                customerId,
                caseId,
                2,
                1_600_000L
            );
        assertThat(secondResult.totalContractedProfitMinor()).isEqualTo(800_000L);
        assertThat(secondResult.outstandingBalanceMinor()).isEqualTo(8_000_000L);
        assertThat(secondResult.remainingInstallmentCount()).isEqualTo(2);

        PaymentScheduleJpaEntity updatedSchedule = paymentScheduleRepository.findByCaseId(caseId).orElseThrow();
        assertThat(updatedSchedule.getVersion()).isEqualTo(versionAfterFirst + 1L);
        assertThat(updatedSchedule.getOutstandingBalanceMinor()).isEqualTo(8_000_000L);

        // Optimistic locking conflict check: flushing stale copy throws ObjectOptimisticLockingFailureException
        PaymentScheduleJpaEntity staleCopyA = paymentScheduleRepository.findByCaseId(caseId).orElseThrow();
        PaymentScheduleJpaEntity staleCopyB = paymentScheduleRepository.findByCaseId(caseId).orElseThrow();
        staleCopyA.updateSchedule(10_800_000L, 800_000L, 7_900_000L, staleCopyA.getInstallmentsJson(), Instant.now());
        paymentScheduleRepository.saveAndFlush(staleCopyA);
        staleCopyB.updateSchedule(10_800_000L, 800_000L, 7_800_000L, staleCopyB.getInstallmentsJson(), Instant.now());
        assertThatThrownBy(() -> paymentScheduleRepository.saveAndFlush(staleCopyB))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.schedule-regenerated.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(2);
        assertThat(events.get(0).getPayloadJson()).contains("9600000");
        assertThat(events.get(1).getPayloadJson()).contains("8000000");

        // Validate live outbox events strictly against AsyncAPI 3.0 contract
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
        assertThat(validator.validateAsyncApiEvents(
            Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml"),
            envelopes
        )).isEmpty();
    }
}
