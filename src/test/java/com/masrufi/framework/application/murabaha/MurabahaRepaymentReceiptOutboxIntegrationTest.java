package com.masrufi.framework.application.murabaha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentReceiptJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentReceiptSpringDataRepository;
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
    void receiptGenerationPersistsBreakdownWithOptimisticLockingAndEmitsOutboxEventAtomically() throws Exception {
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

        String idemKey1 = "idem-msf40-" + suffix;
        String paymentId = "pay-msf40-" + suffix;
        MurabahaJourneyService.RepaymentReceiptResult result =
            journeyService.generateRepaymentReceipt(
                idemKey1,
                UUID.randomUUID().toString(),
                null,
                customerId,
                caseId,
                1,
                paymentId
            );

        assertThat(result.totalPaidMinor()).isEqualTo(2_700_000L);
        assertThat(result.principalAllocatedMinor()).isEqualTo(2_500_000L);
        assertThat(result.profitAllocatedMinor()).isEqualTo(200_000L);
        assertThat(result.interestAccruedMinor()).isEqualTo(0L);

        // Idempotent retry returns cached receipt without emitting a duplicate outbox event
        MurabahaJourneyService.RepaymentReceiptResult retry =
            journeyService.generateRepaymentReceipt(
                idemKey1,
                UUID.randomUUID().toString(),
                null,
                customerId,
                caseId,
                1,
                paymentId
            );
        assertThat(retry.receiptId()).isEqualTo(result.receiptId());

        PaymentReceiptJpaEntity persistedReceipt = paymentReceiptRepository
            .findByCaseIdAndInstallmentNumber(caseId, 1)
            .orElseThrow();
        assertThat(persistedReceipt.getReceiptId()).isEqualTo(result.receiptId());
        assertThat(persistedReceipt.getCaseId()).isEqualTo(caseId);
        assertThat(persistedReceipt.getPaymentId()).isEqualTo(paymentId);
        assertThat(persistedReceipt.getInstallmentNumber()).isEqualTo(1);
        assertThat(persistedReceipt.getTotalPaidMinor()).isEqualTo(2_700_000L);
        assertThat(persistedReceipt.getPrincipalAllocatedMinor()).isEqualTo(2_500_000L);
        assertThat(persistedReceipt.getProfitAllocatedMinor()).isEqualTo(200_000L);
        assertThat(persistedReceipt.getCharityDonationMinor()).isEqualTo(0L);
        assertThat(persistedReceipt.getInterestAccruedMinor()).isEqualTo(0L);
        assertThat(persistedReceipt.getCurrency()).isEqualTo("AED");
        assertThat(persistedReceipt.getIssuedAt()).isNotNull();
        long initialVersion = persistedReceipt.getVersion();
        assertThat(initialVersion).isEqualTo(0L);

        // Reissuing under a new idempotency key preserves the original receiptId and bumps @Version
        MurabahaJourneyService.RepaymentReceiptResult reissued =
            journeyService.generateRepaymentReceipt(
                "idem-msf40-reissue-" + suffix,
                UUID.randomUUID().toString(),
                null,
                customerId,
                caseId,
                1,
                paymentId
            );
        assertThat(reissued.receiptId()).isEqualTo(result.receiptId());
        PaymentReceiptJpaEntity updatedReceipt = paymentReceiptRepository
            .findByCaseIdAndInstallmentNumber(caseId, 1)
            .orElseThrow();
        assertThat(updatedReceipt.getVersion()).isEqualTo(initialVersion + 1L);

        // Reject null reissue timestamp and enforce JPA @Version optimistic locking conflict on stale copy
        assertThatThrownBy(() -> updatedReceipt.recordReissue(null))
            .isInstanceOf(IllegalArgumentException.class);
        PaymentReceiptJpaEntity staleCopyA = paymentReceiptRepository
            .findByCaseIdAndInstallmentNumber(caseId, 1).orElseThrow();
        PaymentReceiptJpaEntity staleCopyB = paymentReceiptRepository
            .findByCaseIdAndInstallmentNumber(caseId, 1).orElseThrow();
        staleCopyA.recordReissue(Instant.now().plusSeconds(10));
        paymentReceiptRepository.saveAndFlush(staleCopyA);
        staleCopyB.recordReissue(Instant.now().plusSeconds(20));
        assertThatThrownBy(() -> paymentReceiptRepository.saveAndFlush(staleCopyB))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        List<OutboxEventJpaEntity> events = outboxRepository.findAll().stream()
            .filter(e -> caseId.equals(e.getPartitionKey())
                && "evt.msf.murabaha.receipt-generated.v1".equals(e.getCeType()))
            .toList();
        assertThat(events).hasSize(2);
        assertThat(events.get(0).getPayloadJson())
            .contains(result.receiptId())
            .contains("2500000")
            .contains("200000");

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
