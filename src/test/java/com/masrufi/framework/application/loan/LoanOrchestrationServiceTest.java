package com.masrufi.framework.application.loan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.masrufi.framework.api.loan.LoanDtos.CreateLoanRequest;
import com.masrufi.framework.api.loan.LoanDtos.LoanAssetDto;
import com.masrufi.framework.api.loan.LoanDtos.LoanPaymentReceiptResponse;
import com.masrufi.framework.api.loan.LoanDtos.LoanSummaryResponse;
import com.masrufi.framework.api.loan.LoanDtos.ProcessLoanPaymentRequest;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.application.service.InMemoryQardHassanLoanRepository;
import com.masrufi.framework.application.service.LoanService;
import com.masrufi.framework.application.service.PaymentValidationException;
import com.masrufi.framework.application.service.UnauthorizedLoanAccessException;
import com.masrufi.framework.infrastructure.persistence.QardHassanLoanRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;

class LoanOrchestrationServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-05T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    @Test
    void handlesCreateReplayConflictRepaymentAndNoPiiOutboxAudit() {
        QardHassanLoanRepository loanRepo = InMemoryQardHassanLoanRepository.create();
        LoanService loanService = new LoanService(loanRepo);
        InMemoryIdempotencyRepo idempotencyRepo = new InMemoryIdempotencyRepo();
        RecordingOutbox outbox = new RecordingOutbox();
        ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        LoanOrchestrationService service = new LoanOrchestrationService(
            loanService,
            idempotencyRepo,
            outbox,
            mapper,
            FIXED_CLOCK
        );

        String fapiId = UUID.randomUUID().toString();
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        CreateLoanRequest createReq = new CreateLoanRequest(
            "lender-1",
            "borrower-1",
            new LoanAssetDto("EQUITY", "HLAL", new BigDecimal("10")),
            new BigDecimal("2500.00"),
            "usd",
            LocalDate.now(FIXED_CLOCK).plusMonths(6),
            "Education"
        );

        assertThrows(PaymentValidationException.class, () -> service.createLoan(
            " ",
            fapiId,
            null,
            null,
            traceparent,
            "loan-officer-1",
            createReq
        ));
        assertThrows(PaymentValidationException.class, () -> service.createLoan(
            "bad\nkey",
            fapiId,
            null,
            null,
            traceparent,
            "loan-officer-1",
            createReq
        ));

        LoanSummaryResponse created = service.createLoan(
            "loan-create-idem-1",
            fapiId,
            "Sat, 05 Dec 2026 12:00:00 GMT",
            "198.51.100.42",
            traceparent,
            "loan-officer-1",
            createReq
        );
        assertEquals("USD", created.principalAmount().currency());
        assertEquals(2, outbox.findByCaseId(created.loanId()).size());
        String auditJson = outbox.findAll().stream()
            .filter(e -> LoanOrchestrationService.EVENT_LOAN_AUDIT.equals(e.ceType()))
            .findFirst()
            .orElseThrow()
            .payloadJson();
        assertTrue(auditJson.contains("\"customerIpPresent\":true"));
        assertTrue(auditJson.contains("\"fapiAuthDatePresent\":true"));
        assertFalse(auditJson.contains("198.51.100.42"), "Audit event must not leak raw customer IP");

        LoanSummaryResponse replayed = service.createLoan(
            "loan-create-idem-1",
            fapiId,
            "Sat, 05 Dec 2026 12:00:00 GMT",
            "198.51.100.42",
            traceparent,
            "loan-officer-1",
            createReq
        );
        assertEquals(created.loanId(), replayed.loanId());
        assertEquals(2, outbox.findByCaseId(created.loanId()).size());

        CreateLoanRequest modifiedCreateReq = new CreateLoanRequest(
            "lender-1",
            "borrower-1",
            new LoanAssetDto("EQUITY", "HLAL", new BigDecimal("10")),
            new BigDecimal("3500.00"),
            "USD",
            LocalDate.now(FIXED_CLOCK).plusMonths(6),
            "Education"
        );
        assertThrows(IdempotencyConflictException.class, () -> service.createLoan(
            "loan-create-idem-1",
            fapiId,
            null,
            null,
            traceparent,
            "loan-officer-1",
            modifiedCreateReq
        ));

        LoanSummaryResponse fetched = service.getLoan(
            created.loanId(),
            "borrower-1",
            false,
            fapiId,
            null,
            null,
            traceparent
        );
        assertEquals(created.loanId(), fetched.loanId());
        assertEquals(1, service.getLoansByBorrower(
            "borrower-1",
            "borrower-1",
            false,
            fapiId,
            null,
            null,
            traceparent
        ).size());

        ProcessLoanPaymentRequest payReq = new ProcessLoanPaymentRequest(
            "borrower-1",
            new BigDecimal("500.00"),
            "usd",
            "PAY-REF-001"
        );
        LoanPaymentReceiptResponse receipt = service.processRepayment(
            created.loanId(),
            "pay-idem-1",
            fapiId,
            "Sat, 05 Dec 2026 12:05:00 GMT",
            "198.51.100.42",
            traceparent,
            "borrower-1",
            false,
            payReq
        );
        assertEquals(new BigDecimal("500.00"), receipt.allocation().principalApplied().amount());
        assertEquals(new BigDecimal("2000.00"), receipt.allocation().remainingBalanceAfterPayment().amount());

        LoanPaymentReceiptResponse replayReceipt = service.processRepayment(
            created.loanId(),
            "pay-idem-1",
            fapiId,
            null,
            null,
            traceparent,
            "borrower-1",
            false,
            payReq
        );
        assertEquals(receipt.paymentId(), replayReceipt.paymentId());

        ProcessLoanPaymentRequest conflictingPayReq = new ProcessLoanPaymentRequest(
            "borrower-1",
            new BigDecimal("600.00"),
            "USD",
            "PAY-REF-001"
        );
        assertThrows(IdempotencyConflictException.class, () -> service.processRepayment(
            created.loanId(),
            "pay-idem-1",
            fapiId,
            null,
            null,
            traceparent,
            "borrower-1",
            false,
            conflictingPayReq
        ));

        // BOLA principal spoofing check fails closed before idempotency/repayment and emits denied audit event
        assertThrows(UnauthorizedLoanAccessException.class, () -> service.processRepayment(
            created.loanId(),
            "spoof-key-1",
            fapiId,
            null,
            null,
            traceparent,
            "borrower-99",
            false,
            payReq
        ));
        assertTrue(outbox.findByCaseId(created.loanId()).stream()
            .anyMatch(e -> e.payloadJson().contains("\"LOAN_REPAYMENT_DENIED\"")));

        // Cross-scope X-Idempotency-Key reuse on a distinct loan/principal succeeds cleanly
        CreateLoanRequest secondCreateReq = new CreateLoanRequest(
            "lender-1",
            "borrower-2",
            new LoanAssetDto("EQUITY", "HLAL", new BigDecimal("5")),
            new BigDecimal("1000.00"),
            "USD",
            LocalDate.now(FIXED_CLOCK).plusMonths(6),
            "Working capital"
        );
        LoanSummaryResponse secondLoan = service.createLoan(
            "loan-create-idem-1",
            fapiId,
            null,
            null,
            traceparent,
            "loan-officer-2",
            secondCreateReq
        );
        assertNotEquals(created.loanId(), secondLoan.loanId());

        LoanPaymentReceiptResponse secondReceipt = service.processRepayment(
            secondLoan.loanId(),
            "pay-idem-1",
            fapiId,
            null,
            null,
            traceparent,
            "borrower-2",
            false,
            new ProcessLoanPaymentRequest("borrower-2", new BigDecimal("250.00"), "USD", "PAY-REF-002")
        );
        assertEquals("pay-idem-1", secondReceipt.idempotencyKey());
        assertNotEquals(receipt.paymentId(), secondReceipt.paymentId());
    }

    private static final class InMemoryIdempotencyRepo implements IdempotencyRepositoryPort {
        private final Map<String, DurableIdempotencyRecord> map = new ConcurrentHashMap<>();

        @Override
        public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey) {
            return Optional.ofNullable(map.get(DurableIdempotencyRecord.buildRecordId(scope, idempotencyKey)));
        }

        @Override
        public DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord record) {
            map.put(record.recordId(), record);
            return record;
        }

        @Override
        public void deleteAndFlush(String recordId) {
            map.remove(recordId);
        }
    }

    private static final class RecordingOutbox implements OutboxPublishPort {
        private final List<MurabahaOutboxEvent> events = new ArrayList<>();

        @Override
        public PublishConfirmation publish(MurabahaOutboxEvent event) {
            events.add(event.withConfirmedAt(FIXED_NOW));
            return new PublishConfirmation(event.ceId(), FIXED_NOW);
        }

        @Override
        public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
            return events.stream().filter(e -> caseId.equals(e.partitionKey())).toList();
        }

        @Override
        public List<MurabahaOutboxEvent> findAll() {
            return List.copyOf(events);
        }

        @Override
        public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
            return events.stream().filter(e -> mandateIds.contains(e.mandateId())).toList();
        }
    }
}
