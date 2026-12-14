package com.masrufi.framework.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.idempotency.FinancialIdempotencyService;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.domain.common.Money;
import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import com.masrufi.framework.infrastructure.persistence.QardHassanLoanRepository;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class PaymentServiceTest {

    private static final String FAPI_ID = "fapi-interaction-pay-001";
    private static final Instant FIXED_INSTANT = Instant.parse("2026-12-03T12:30:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC);

    private LoanService loanService;
    private PaymentService paymentService;
    private LoanSummary loan;

    @BeforeEach
    void setUp() {
        QardHassanLoanRepository repository = InMemoryQardHassanLoanRepository.create();
        loanService = new LoanService(repository, FIXED_CLOCK);
        paymentService = new PaymentService(loanService, FIXED_CLOCK);

        loan = loanService.createLoan(new CreateLoanCommand(
                "lender-1",
                "borrower-1",
                new QardHassanLoan.Asset("Cryptocurrency", "ETH", new BigDecimal("2.00")),
                new Money(new BigDecimal("2.00"), "ETH"),
                LocalDate.of(2027, 3, 3),
                "Course funding",
                FAPI_ID
        ));
    }

    @Test
    void shouldProcessPaymentAndRecordReceiptAndHistory() {
        ProcessPaymentCommand command = new ProcessPaymentCommand(
                loan.loanId(),
                "borrower-1",
                new Money(new BigDecimal("0.75"), "ETH"),
                "idem-key-001",
                FAPI_ID,
                "REF-100"
        );

        PaymentReceipt receipt = paymentService.processPayment(command, false);

        assertNotNull(receipt.paymentId());
        assertEquals(loan.loanId(), receipt.loanId());
        assertEquals("borrower-1", receipt.payerId());
        assertEquals(new Money(new BigDecimal("0.75"), "ETH"), receipt.amount());
        assertEquals(new Money(new BigDecimal("0.75"), "ETH"), receipt.allocation().principalApplied());
        assertEquals(Money.ofZero("ETH"), receipt.allocation().voluntaryHiba());
        assertEquals(new Money(new BigDecimal("1.25"), "ETH"), receipt.allocation().remainingBalanceAfterPayment());
        assertEquals("idem-key-001", receipt.idempotencyKey());
        assertEquals(FAPI_ID, receipt.fapiInteractionId());
        assertEquals("REF-100", receipt.paymentReference());
        assertEquals(PaymentReceipt.PaymentStatus.COMPLETED, receipt.status());
        assertEquals(FIXED_INSTANT, receipt.processedAt());

        Optional<PaymentReceipt> byId = paymentService.getPaymentById(receipt.paymentId(), "borrower-1", false, FAPI_ID);
        assertTrue(byId.isPresent());
        assertEquals(receipt, byId.get());

        Optional<PaymentReceipt> byKey = paymentService.getPaymentByIdempotencyKey("idem-key-001", "lender-1", false, FAPI_ID);
        assertTrue(byKey.isPresent());
        assertEquals(receipt, byKey.get());

        List<PaymentReceipt> history = paymentService.getPaymentHistory(loan.loanId(), "borrower-1", false, FAPI_ID);
        assertEquals(1, history.size());
        assertEquals(receipt, history.get(0));
    }

    @Test
    void shouldReplayIdenticalIdempotencyKeyWithoutDoubleCharging() {
        ProcessPaymentCommand command = new ProcessPaymentCommand(
                loan.loanId(),
                "borrower-1",
                new Money(new BigDecimal("0.50"), "ETH"),
                "idem-key-replay",
                FAPI_ID,
                null
        );

        PaymentReceipt first = paymentService.processPayment(command, false);
        PaymentReceipt replay = paymentService.processPayment(command, false);

        assertEquals(first, replay);
        assertEquals("", first.paymentReference());
        assertEquals(
                new Money(new BigDecimal("1.50"), "ETH"),
                loanService.getRemainingBalance(loan.loanId(), "borrower-1", false, FAPI_ID)
        );
        assertEquals(1, paymentService.getPaymentHistory(loan.loanId(), "borrower-1", false, FAPI_ID).size());
    }

    @Test
    void shouldThrowIdempotencyConflictWhenKeyReusedWithDifferentParameters() {
        paymentService.processPayment(new ProcessPaymentCommand(
                loan.loanId(), "borrower-1", new Money(new BigDecimal("0.50"), "ETH"), "idem-conflict", FAPI_ID, "REF-1"
        ), false);

        IdempotencyConflictException ex = assertThrows(
                IdempotencyConflictException.class,
                () -> paymentService.processPayment(new ProcessPaymentCommand(
                        loan.loanId(), "borrower-1", new Money(new BigDecimal("0.60"), "ETH"), "idem-conflict", FAPI_ID, "REF-2"
                ), false)
        );
        assertEquals("idem-conflict", ex.getIdempotencyKey());

        assertThrows(IdempotencyConflictException.class,
                () -> paymentService.processPayment(new ProcessPaymentCommand(
                        "other-loan-id", "borrower-1", new Money(new BigDecimal("0.50"), "ETH"), "idem-conflict", FAPI_ID, "REF-3"
                ), false));
        assertThrows(IdempotencyConflictException.class,
                () -> paymentService.processPayment(new ProcessPaymentCommand(
                        loan.loanId(), "other-payer", new Money(new BigDecimal("0.50"), "ETH"), "idem-conflict", FAPI_ID, "REF-4"
                ), false));
    }

    @Test
    void shouldHandleConcurrentIdempotentReplaysAndNotPoisonKeyOnFailure() throws Exception {
        assertThrows(LoanNotFoundException.class, () -> paymentService.processPayment(
                new ProcessPaymentCommand("missing-loan", "borrower-1", new Money(new BigDecimal("0.25"), "ETH"),
                        "idem-retry-after-fail", FAPI_ID, "REF-ERR"), false));

        ProcessPaymentCommand validCommand = new ProcessPaymentCommand(
                loan.loanId(), "borrower-1", new Money(new BigDecimal("0.25"), "ETH"),
                "  idem-retry-after-fail  ", FAPI_ID, "REF-OK"
        );

        int threads = 4;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<PaymentReceipt> task = () -> {
                ready.countDown();
                start.await();
                return paymentService.processPayment(validCommand, false);
            };
            List<Future<PaymentReceipt>> futures = List.of(
                    executor.submit(task),
                    executor.submit(task),
                    executor.submit(task),
                    executor.submit(task)
            );
            ready.await();
            start.countDown();

            PaymentReceipt first = futures.get(0).get();
            for (Future<PaymentReceipt> future : futures) {
                assertEquals(first, future.get());
            }
            assertEquals("idem-retry-after-fail", first.idempotencyKey());
            assertEquals(1, paymentService.getPaymentHistory(loan.loanId(), "borrower-1", false, FAPI_ID).size());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldAllowPrivilegedRoleToProcessPaymentOnBehalfOfBorrower() {
        PaymentReceipt receipt = paymentService.processPayment(new ProcessPaymentCommand(
                loan.loanId(),
                "officer-42",
                new Money(new BigDecimal("1.00"), "ETH"),
                "idem-officer-1",
                FAPI_ID,
                "BRANCH-CASH"
        ), true);

        assertEquals(PaymentReceipt.PaymentStatus.COMPLETED, receipt.status());
        assertEquals(new Money(new BigDecimal("1.00"), "ETH"), receipt.allocation().remainingBalanceAfterPayment());
    }

    @Test
    void shouldRejectInvalidPaymentCommands() {
        assertThrows(PaymentValidationException.class, () -> paymentService.processPayment(null, false));
        assertThrows(PaymentValidationException.class, () -> paymentService.processPayment(
                new ProcessPaymentCommand(loan.loanId(), "borrower-1", new Money(new BigDecimal("0.50"), "ETH"),
                        "idem-1", " ", "REF"), false));
        assertThrows(PaymentValidationException.class, () -> paymentService.processPayment(
                new ProcessPaymentCommand(loan.loanId(), "borrower-1", new Money(new BigDecimal("0.50"), "ETH"),
                        "", FAPI_ID, "REF"), false));
        assertThrows(PaymentValidationException.class, () -> paymentService.processPayment(
                new ProcessPaymentCommand(loan.loanId(), "borrower-1", null,
                        "idem-2b", FAPI_ID, "REF"), false));
        assertThrows(PaymentValidationException.class, () -> paymentService.processPayment(
                new ProcessPaymentCommand(loan.loanId(), "borrower-1", Money.ofZero("ETH"),
                        "idem-2", FAPI_ID, "REF"), false));
        assertThrows(PaymentValidationException.class, () -> paymentService.processPayment(
                new ProcessPaymentCommand(loan.loanId(), "borrower-1", new Money(new BigDecimal("-0.10"), "ETH"),
                        "idem-2c", FAPI_ID, "REF"), false));
        assertThrows(PaymentValidationException.class, () -> paymentService.processPayment(
                new ProcessPaymentCommand(loan.loanId(), "borrower-1", new Money(new BigDecimal("0.50"), "BTC"),
                        "idem-3", FAPI_ID, "REF"), false));
        assertThrows(UnauthorizedLoanAccessException.class, () -> paymentService.processPayment(
                new ProcessPaymentCommand(loan.loanId(), "intruder-1", new Money(new BigDecimal("0.50"), "ETH"),
                        "idem-4", FAPI_ID, "REF"), false));
    }

    @Test
    void shouldEnforceAuthorizationAndHandleEmptyResultsOnQueries() {
        assertTrue(paymentService.getPaymentById("missing", "borrower-1", false, FAPI_ID).isEmpty());
        assertTrue(paymentService.getPaymentByIdempotencyKey("missing-key", "borrower-1", false, FAPI_ID).isEmpty());
        assertTrue(paymentService.getPaymentHistory(loan.loanId(), "borrower-1", false, FAPI_ID).isEmpty());

        PaymentReceipt receipt = paymentService.processPayment(new ProcessPaymentCommand(
                loan.loanId(), "borrower-1", new Money(new BigDecimal("0.25"), "ETH"), "idem-auth-1", FAPI_ID, "REF"
        ), false);

        assertThrows(UnauthorizedLoanAccessException.class,
                () -> paymentService.getPaymentById(receipt.paymentId(), "intruder-1", false, FAPI_ID));
        assertThrows(UnauthorizedLoanAccessException.class,
                () -> paymentService.getPaymentByIdempotencyKey("idem-auth-1", "intruder-1", false, FAPI_ID));
        assertThrows(UnauthorizedLoanAccessException.class,
                () -> paymentService.getPaymentHistory(loan.loanId(), "intruder-1", false, FAPI_ID));
    }

    @Test
    void shouldRecordMultiplePaymentsAndVoluntaryHibaInOrder() {
        PaymentReceipt first = paymentService.processPayment(new ProcessPaymentCommand(
                loan.loanId(), "borrower-1", new Money(new BigDecimal("1.50"), "ETH"), "idem-seq-1", FAPI_ID, "REF-1"
        ), false);
        PaymentReceipt second = paymentService.processPayment(new ProcessPaymentCommand(
                loan.loanId(), "borrower-1", new Money(new BigDecimal("0.75"), "ETH"), "idem-seq-2", FAPI_ID, "REF-2"
        ), false);

        assertEquals(new Money(new BigDecimal("0.50"), "ETH"), second.allocation().principalApplied());
        assertEquals(new Money(new BigDecimal("0.25"), "ETH"), second.allocation().voluntaryHiba());
        assertEquals(new Money(new BigDecimal("-0.25"), "ETH"), second.allocation().remainingBalanceAfterPayment());

        List<PaymentReceipt> history = paymentService.getPaymentHistory(loan.loanId(), "officer-1", true, FAPI_ID);
        assertEquals(List.of(first, second), history);
    }

    @Test
    void shouldValidateConstructorArguments() {
        assertThrows(IllegalArgumentException.class, () -> new PaymentService(null, FIXED_CLOCK));
        assertThrows(IllegalArgumentException.class, () -> new PaymentService(loanService, null));
        assertNotNull(new PaymentService(loanService));
    }

    @Test
    void shouldPersistAndReplayReceiptsAcrossServiceInstancesViaFinancialIdempotencyService() {
        Map<String, IdempotencyRepositoryPort.DurableIdempotencyRecord> durableMap = new HashMap<>();
        IdempotencyRepositoryPort durablePort = new IdempotencyRepositoryPort() {
            @Override
            public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey) {
                return Optional.ofNullable(durableMap.get(DurableIdempotencyRecord.buildRecordId(scope, idempotencyKey)));
            }

            @Override
            public DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord record) {
                durableMap.put(record.recordId(), record);
                return record;
            }

            @Override
            public void deleteAndFlush(String recordId) {
                durableMap.remove(recordId);
            }
        };
        IdempotencyProperties props = new IdempotencyProperties();
        props.setRequireDurableStore(true);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        FinancialIdempotencyService idemService = new FinancialIdempotencyService(props, durablePort, mapper, FIXED_CLOCK);

        PaymentService nodeA = new PaymentService(loanService, idemService, FIXED_CLOCK);
        PaymentReceipt first = nodeA.processPayment(new ProcessPaymentCommand(
                loan.loanId(), "borrower-1", new Money(new BigDecimal("0.60"), "ETH"), "durable-pay-1", FAPI_ID, "REF-A"
        ), false);

        // Fresh PaymentService node (empty local ConcurrentHashMap) replays deterministically from durable store
        PaymentService nodeB = new PaymentService(loanService, idemService, FIXED_CLOCK);
        PaymentReceipt replay = nodeB.processPayment(new ProcessPaymentCommand(
                loan.loanId(), "borrower-1", new Money(new BigDecimal("0.60"), "ETH"), "durable-pay-1", FAPI_ID, "REF-A"
        ), false);
        assertEquals(first.paymentId(), replay.paymentId());
        assertEquals(first.amount(), replay.amount());
        assertEquals(first.allocation().remainingBalanceAfterPayment(), replay.allocation().remainingBalanceAfterPayment());

        assertThrows(IdempotencyConflictException.class, () -> nodeB.processPayment(new ProcessPaymentCommand(
                loan.loanId(), "borrower-1", new Money(new BigDecimal("0.90"), "ETH"), "durable-pay-1", FAPI_ID, "REF-B"
        ), false));
    }
}
