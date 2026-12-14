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
import com.masrufi.framework.application.waterfall.PaymentWaterfallCommand;
import com.masrufi.framework.application.waterfall.WaterfallAccountMode;
import com.masrufi.framework.application.waterfall.WaterfallAllocationResult;
import com.masrufi.framework.domain.common.Money;
import com.masrufi.framework.infrastructure.persistence.QardHassanLoanRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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

    @Test
    void enforcesQardHassanWaterfallGuardsAtomicRepaymentFullFingerprintCrossActorAndTtlExpiry() {
        QardHassanLoanRepository loanRepo = InMemoryQardHassanLoanRepository.create();
        MutableClock mutableClock = new MutableClock(FIXED_NOW);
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
            mutableClock
        );

        String fapiId = UUID.randomUUID().toString();
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        LocalDate today = LocalDate.now(mutableClock);

        LoanSummaryResponse loan = service.createLoan(
            "wf-loan-create-1",
            fapiId,
            null,
            null,
            traceparent,
            "loan-officer-1",
            new CreateLoanRequest(
                "lender-1",
                "borrower-1",
                new LoanAssetDto("EQUITY", "HLAL", new BigDecimal("10")),
                new BigDecimal("1000.00"),
                "USD",
                today.plusMonths(6),
                "Qard Hassan waterfall test"
            )
        );

        PaymentWaterfallCommand baseCmd = new PaymentWaterfallCommand(
            loan.loanId(),
            "borrower-1",
            new Money(new BigDecimal("250.00"), "USD"),
            new Money(new BigDecimal("10.00"), "USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("1000.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            20,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            true,
            false,
            null,
            today,
            today,
            BigDecimal.ZERO,
            fapiId,
            "wf-idem-1",
            "WF-REF-1"
        );

        // 1. Rejects CONVENTIONAL_BANKING on QardHassanLoan
        assertThrows(PaymentValidationException.class, () -> service.processWaterfallPayment(
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1",
                baseCmd.paymentAmount(), baseCmd.existingFeesDue(), baseCmd.accruedInterestDue(),
                baseCmd.principalDue(), baseCmd.overdueInstallmentAmount(), baseCmd.daysPastDue(),
                WaterfallAccountMode.CONVENTIONAL_BANKING,
                true, false, null, today, today, BigDecimal.ZERO, fapiId, "wf-conv", null
            ),
            null, null, traceparent, "loan-officer-1", true
        ));

        // 2. Rejects accruedInterestDue > 0 on QardHassanLoan
        assertThrows(PaymentValidationException.class, () -> service.processWaterfallPayment(
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1",
                baseCmd.paymentAmount(), baseCmd.existingFeesDue(), new Money(new BigDecimal("10.00"), "USD"),
                baseCmd.principalDue(), baseCmd.overdueInstallmentAmount(), baseCmd.daysPastDue(),
                WaterfallAccountMode.SHARIA_ZERO_RIBA,
                true, false, null, today, today, BigDecimal.ZERO, fapiId, "wf-int", null
            ),
            null, null, traceparent, "loan-officer-1", true
        ));

        // 3. Rejects currency mismatch against loaded QardHassanLoan
        assertThrows(PaymentValidationException.class, () -> service.processWaterfallPayment(
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1",
                new Money(new BigDecimal("250.00"), "EUR"),
                Money.ofZero("EUR"), Money.ofZero("EUR"), new Money(new BigDecimal("500.00"), "EUR"),
                Money.ofZero("EUR"), 0, WaterfallAccountMode.SHARIA_ZERO_RIBA,
                true, false, null, today, today, BigDecimal.ZERO, fapiId, "wf-ccy", null
            ),
            null, null, traceparent, "loan-officer-1", true
        ));

        // 4. Rejects principalDue > remaining balance
        assertThrows(PaymentValidationException.class, () -> service.processWaterfallPayment(
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1",
                baseCmd.paymentAmount(), baseCmd.existingFeesDue(), baseCmd.accruedInterestDue(),
                new Money(new BigDecimal("1200.00"), "USD"),
                baseCmd.overdueInstallmentAmount(), baseCmd.daysPastDue(),
                WaterfallAccountMode.SHARIA_ZERO_RIBA,
                true, false, null, today, today, BigDecimal.ZERO, fapiId, "wf-over-prin", null
            ),
            null, null, traceparent, "loan-officer-1", true
        ));

        // 5. Successful SHARIA_ZERO_RIBA allocation segregates charityAmountRouted and updates QardHassanLoan atomically
        WaterfallAllocationResult allocated = service.processWaterfallPayment(
            baseCmd,
            null, null, traceparent, "loan-officer-1", true
        );
        assertEquals(new Money(new BigDecimal("10.00"), "USD"), allocated.feesApplied());
        assertEquals(new Money(new BigDecimal("25.00"), "USD"), allocated.charityAmountRouted());
        assertEquals(new Money(new BigDecimal("215.00"), "USD"), allocated.principalApplied());

        LoanSummaryResponse updatedLoan = service.getLoan(
            loan.loanId(), "loan-officer-1", true, fapiId, null, null, traceparent
        );
        assertEquals(new BigDecimal("215.00"), updatedLoan.amountRepaid().amount());
        assertEquals(new BigDecimal("785.00"), updatedLoan.remainingBalance().amount());

        // 6. Changing ANY of the 7 previously-omitted fields on same X-Idempotency-Key -> 409 Conflict
        List<PaymentWaterfallCommand> mutatedCommands = List.of(
            // overdueInstallmentAmount
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1", baseCmd.paymentAmount(), baseCmd.existingFeesDue(),
                baseCmd.accruedInterestDue(), baseCmd.principalDue(),
                new Money(new BigDecimal("400.00"), "USD"),
                baseCmd.daysPastDue(), baseCmd.accountMode(), baseCmd.feeAuthorizedByAgreement(),
                baseCmd.activeValidationDispute(), baseCmd.servicingTransferDaysElapsed(),
                baseCmd.paymentReceivedDate(), baseCmd.creditedDate(), baseCmd.contractPenaltyApr(),
                fapiId, "wf-idem-1", baseCmd.paymentReference()
            ),
            // feeAuthorizedByAgreement
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1", baseCmd.paymentAmount(), baseCmd.existingFeesDue(),
                baseCmd.accruedInterestDue(), baseCmd.principalDue(), baseCmd.overdueInstallmentAmount(),
                baseCmd.daysPastDue(), baseCmd.accountMode(), false,
                baseCmd.activeValidationDispute(), baseCmd.servicingTransferDaysElapsed(),
                baseCmd.paymentReceivedDate(), baseCmd.creditedDate(), baseCmd.contractPenaltyApr(),
                fapiId, "wf-idem-1", baseCmd.paymentReference()
            ),
            // activeValidationDispute
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1", baseCmd.paymentAmount(), baseCmd.existingFeesDue(),
                baseCmd.accruedInterestDue(), baseCmd.principalDue(), baseCmd.overdueInstallmentAmount(),
                baseCmd.daysPastDue(), baseCmd.accountMode(), baseCmd.feeAuthorizedByAgreement(),
                true, baseCmd.servicingTransferDaysElapsed(),
                baseCmd.paymentReceivedDate(), baseCmd.creditedDate(), baseCmd.contractPenaltyApr(),
                fapiId, "wf-idem-1", baseCmd.paymentReference()
            ),
            // servicingTransferDaysElapsed
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1", baseCmd.paymentAmount(), baseCmd.existingFeesDue(),
                baseCmd.accruedInterestDue(), baseCmd.principalDue(), baseCmd.overdueInstallmentAmount(),
                baseCmd.daysPastDue(), baseCmd.accountMode(), baseCmd.feeAuthorizedByAgreement(),
                baseCmd.activeValidationDispute(), 15,
                baseCmd.paymentReceivedDate(), baseCmd.creditedDate(), baseCmd.contractPenaltyApr(),
                fapiId, "wf-idem-1", baseCmd.paymentReference()
            ),
            // paymentReceivedDate
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1", baseCmd.paymentAmount(), baseCmd.existingFeesDue(),
                baseCmd.accruedInterestDue(), baseCmd.principalDue(), baseCmd.overdueInstallmentAmount(),
                baseCmd.daysPastDue(), baseCmd.accountMode(), baseCmd.feeAuthorizedByAgreement(),
                baseCmd.activeValidationDispute(), baseCmd.servicingTransferDaysElapsed(),
                today.minusDays(1), baseCmd.creditedDate(), baseCmd.contractPenaltyApr(),
                fapiId, "wf-idem-1", baseCmd.paymentReference()
            ),
            // creditedDate
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1", baseCmd.paymentAmount(), baseCmd.existingFeesDue(),
                baseCmd.accruedInterestDue(), baseCmd.principalDue(), baseCmd.overdueInstallmentAmount(),
                baseCmd.daysPastDue(), baseCmd.accountMode(), baseCmd.feeAuthorizedByAgreement(),
                baseCmd.activeValidationDispute(), baseCmd.servicingTransferDaysElapsed(),
                baseCmd.paymentReceivedDate(), today.minusDays(1), baseCmd.contractPenaltyApr(),
                fapiId, "wf-idem-1", baseCmd.paymentReference()
            ),
            // contractPenaltyApr
            new PaymentWaterfallCommand(
                loan.loanId(), "borrower-1", baseCmd.paymentAmount(), baseCmd.existingFeesDue(),
                baseCmd.accruedInterestDue(), baseCmd.principalDue(), baseCmd.overdueInstallmentAmount(),
                baseCmd.daysPastDue(), baseCmd.accountMode(), baseCmd.feeAuthorizedByAgreement(),
                baseCmd.activeValidationDispute(), baseCmd.servicingTransferDaysElapsed(),
                baseCmd.paymentReceivedDate(), baseCmd.creditedDate(), new BigDecimal("0.10"),
                fapiId, "wf-idem-1", baseCmd.paymentReference()
            )
        );
        for (PaymentWaterfallCommand mutated : mutatedCommands) {
            assertThrows(IdempotencyConflictException.class, () -> service.processWaterfallPayment(
                mutated, null, null, traceparent, "loan-officer-1", true
            ));
        }

        // 7. Cross-actor reuse of same X-Idempotency-Key on same loanId -> IdempotencyConflictException (409)
        assertThrows(IdempotencyConflictException.class, () -> service.processWaterfallPayment(
            baseCmd, null, null, traceparent, "loan-officer-2", true
        ));

        // 8. Reusing expired key after 24h TTL succeeds cleanly
        mutableClock.advance(java.time.Duration.ofHours(25));
        PaymentWaterfallCommand postTtlCmd = new PaymentWaterfallCommand(
            loan.loanId(),
            "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("785.00"), "USD"),
            Money.ofZero("USD"),
            0,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            true,
            false,
            null,
            today,
            today,
            BigDecimal.ZERO,
            fapiId,
            "wf-idem-1",
            "WF-REF-2"
        );
        WaterfallAllocationResult postTtl = service.processWaterfallPayment(
            postTtlCmd, null, null, traceparent, "loan-officer-1", true
        );
        assertNotEquals(allocated.allocationId(), postTtl.allocationId());
        assertEquals(new Money(new BigDecimal("100.00"), "USD"), postTtl.principalApplied());
        assertEquals(new BigDecimal("685.00"), service.getLoan(
            loan.loanId(), "loan-officer-1", true, fapiId, null, null, traceparent
        ).remainingBalance().amount());
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant initial) {
            this.instant = initial;
        }

        void advance(java.time.Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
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
