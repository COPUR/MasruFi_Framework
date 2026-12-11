package com.masrufi.framework.application.service;

import com.masrufi.framework.application.idempotency.FinancialIdempotencyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Banking-compliant payment processing service providing idempotent, FAPI-correlated
 * repayment execution and ledger queries for SecureLoanController.
 */
@Service
public class PaymentService {

    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentService.class);

    private final LoanService loanService;
    private final FinancialIdempotencyService financialIdempotencyService;
    private final Clock clock;

    private final ConcurrentHashMap<String, PaymentReceipt> receiptsByIdempotencyKey = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PaymentReceipt> receiptsByPaymentId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<PaymentReceipt>> receiptsByLoanId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> idempotencyLocks = new ConcurrentHashMap<>();

    @Autowired
    public PaymentService(
            LoanService loanService,
            ObjectProvider<FinancialIdempotencyService> idempotencyServiceProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        this(
                loanService,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC()
        );
    }

    public PaymentService(LoanService loanService) {
        this(loanService, (FinancialIdempotencyService) null, Clock.systemUTC());
    }

    PaymentService(LoanService loanService, Clock clock) {
        this(loanService, (FinancialIdempotencyService) null, clock);
    }

    PaymentService(
            LoanService loanService,
            FinancialIdempotencyService financialIdempotencyService,
            Clock clock
    ) {
        if (loanService == null) {
            throw new IllegalArgumentException("loanService must not be null");
        }
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.loanService = loanService;
        this.financialIdempotencyService = financialIdempotencyService;
        this.clock = clock;
    }

    @Transactional
    public PaymentReceipt processPayment(ProcessPaymentCommand command, boolean privilegedRole) {
        if (command == null) {
            throw new PaymentValidationException("ProcessPaymentCommand must not be null.");
        }
        String fapiId = LoanService.requireValidHeader(command.fapiInteractionId(), "X-FAPI-Interaction-ID");
        String idempotencyKey = LoanService.requireValidHeader(command.idempotencyKey(), "X-Idempotency-Key");
        String loanId = LoanService.requireNonBlank(command.loanId(), "loanId");
        String payerId = LoanService.requireNonBlank(command.payerId(), "payerId");
        if (command.amount() == null || command.amount().getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new PaymentValidationException("Payment amount must be strictly positive.");
        }

        if (financialIdempotencyService != null) {
            String fp = FinancialIdempotencyService.fingerprint(
                    "payment:process:" + loanId + "|" + payerId + "|"
                            + command.amount().getAmount().stripTrailingZeros().toPlainString()
                            + "|" + command.amount().getCurrency()
            );
            PaymentReceipt durableReceipt = financialIdempotencyService.executeFinancialOperation(
                    "payment:process",
                    payerId,
                    idempotencyKey,
                    fp,
                    PaymentReceipt.class,
                    () -> executeRepaymentInternal(command, privilegedRole, fapiId, idempotencyKey, loanId, payerId)
            );
            indexReceiptIfAbsent(idempotencyKey, loanId, durableReceipt);
            return durableReceipt;
        }

        Object lock = idempotencyLocks.computeIfAbsent(idempotencyKey, key -> new Object());
        synchronized (lock) {
            PaymentReceipt existing = receiptsByIdempotencyKey.get(idempotencyKey);
            if (existing != null) {
                if (matchesRequest(existing, loanId, payerId, command)) {
                    LOGGER.info("Idempotent payment replay paymentId={} loanId={} fapiInteractionId={}",
                            existing.paymentId(), loanId, fapiId);
                    return existing;
                }
                LOGGER.warn("Idempotency conflict loanId={} fapiInteractionId={}", loanId, fapiId);
                throw new IdempotencyConflictException(
                        idempotencyKey,
                        "X-Idempotency-Key was already used with different payment parameters."
                );
            }

            return executeRepaymentInternal(command, privilegedRole, fapiId, idempotencyKey, loanId, payerId);
        }
    }

    private PaymentReceipt executeRepaymentInternal(
            ProcessPaymentCommand command,
            boolean privilegedRole,
            String fapiId,
            String idempotencyKey,
            String loanId,
            String payerId
    ) {
        PaymentAllocation allocation = loanService.applyRepayment(
                loanId,
                payerId,
                command.amount(),
                privilegedRole,
                fapiId
        );

        String normalizedReference = command.paymentReference() == null
                ? ""
                : command.paymentReference().trim();

        PaymentReceipt receipt = new PaymentReceipt(
                UUID.randomUUID().toString(),
                loanId,
                payerId,
                command.amount(),
                allocation,
                idempotencyKey,
                fapiId,
                normalizedReference,
                PaymentReceipt.PaymentStatus.COMPLETED,
                Instant.now(clock)
        );

        indexReceiptIfAbsent(idempotencyKey, loanId, receipt);

        LOGGER.info("Payment processed paymentId={} loanId={} fapiInteractionId={} currency={}",
                receipt.paymentId(), loanId, fapiId, command.amount().getCurrency());
        return receipt;
    }

    private void indexReceiptIfAbsent(String idempotencyKey, String loanId, PaymentReceipt receipt) {
        receiptsByIdempotencyKey.putIfAbsent(idempotencyKey, receipt);
        if (receiptsByPaymentId.putIfAbsent(receipt.paymentId(), receipt) == null) {
            receiptsByLoanId
                    .computeIfAbsent(loanId, key -> Collections.synchronizedList(new ArrayList<>()))
                    .add(receipt);
        }
    }

    public Optional<PaymentReceipt> getPaymentById(
            String paymentId,
            String requestingActorId,
            boolean privilegedRole,
            String fapiInteractionId
    ) {
        String fapiId = LoanService.requireValidHeader(fapiInteractionId, "X-FAPI-Interaction-ID");
        String normalizedPaymentId = LoanService.requireNonBlank(paymentId, "paymentId");
        String actorId = LoanService.requireNonBlank(requestingActorId, "requestingActorId");

        PaymentReceipt receipt = receiptsByPaymentId.get(normalizedPaymentId);
        if (receipt == null) {
            return Optional.empty();
        }

        loanService.getLoan(receipt.loanId(), actorId, privilegedRole, fapiId);
        return Optional.of(receipt);
    }

    public Optional<PaymentReceipt> getPaymentByIdempotencyKey(
            String idempotencyKey,
            String requestingActorId,
            boolean privilegedRole,
            String fapiInteractionId
    ) {
        String fapiId = LoanService.requireValidHeader(fapiInteractionId, "X-FAPI-Interaction-ID");
        String normalizedKey = LoanService.requireValidHeader(idempotencyKey, "X-Idempotency-Key");
        String actorId = LoanService.requireNonBlank(requestingActorId, "requestingActorId");

        PaymentReceipt receipt = receiptsByIdempotencyKey.get(normalizedKey);
        if (receipt == null) {
            return Optional.empty();
        }

        loanService.getLoan(receipt.loanId(), actorId, privilegedRole, fapiId);
        return Optional.of(receipt);
    }

    public List<PaymentReceipt> getPaymentHistory(
            String loanId,
            String requestingActorId,
            boolean privilegedRole,
            String fapiInteractionId
    ) {
        String fapiId = LoanService.requireValidHeader(fapiInteractionId, "X-FAPI-Interaction-ID");
        String normalizedLoanId = LoanService.requireNonBlank(loanId, "loanId");
        String actorId = LoanService.requireNonBlank(requestingActorId, "requestingActorId");

        loanService.getLoan(normalizedLoanId, actorId, privilegedRole, fapiId);

        List<PaymentReceipt> history = receiptsByLoanId.get(normalizedLoanId);
        if (history == null) {
            return List.of();
        }
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    private boolean matchesRequest(
            PaymentReceipt existing,
            String loanId,
            String payerId,
            ProcessPaymentCommand command
    ) {
        return existing.loanId().equals(loanId)
                && existing.payerId().equals(payerId)
                && existing.amount().equals(command.amount());
    }
}
