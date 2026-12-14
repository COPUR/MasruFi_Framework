package com.masrufi.framework.application.loan;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.loan.LoanDtos.CreateLoanRequest;
import com.masrufi.framework.api.loan.LoanDtos.LoanPaymentHistoryResponse;
import com.masrufi.framework.api.loan.LoanDtos.LoanPaymentReceiptResponse;
import com.masrufi.framework.api.loan.LoanDtos.LoanSummaryResponse;
import com.masrufi.framework.api.loan.LoanDtos.MoneyDto;
import com.masrufi.framework.api.loan.LoanDtos.PaymentAllocationDto;
import com.masrufi.framework.api.loan.LoanDtos.ProcessLoanPaymentRequest;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.idempotency.FinancialIdempotencyService;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.IdempotencyStore;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.service.CreateLoanCommand;
import com.masrufi.framework.application.service.LoanService;
import com.masrufi.framework.application.service.LoanSummary;
import com.masrufi.framework.application.service.PaymentAllocation;
import com.masrufi.framework.application.service.PaymentReceipt;
import com.masrufi.framework.application.service.PaymentValidationException;
import com.masrufi.framework.application.service.UnauthorizedLoanAccessException;
import com.masrufi.framework.application.waterfall.PaymentAllocationWaterfallService;
import com.masrufi.framework.application.waterfall.PaymentWaterfallCommand;
import com.masrufi.framework.application.waterfall.PaymentWaterfallProperties;
import com.masrufi.framework.application.waterfall.WaterfallAllocationResult;
import com.masrufi.framework.domain.common.Money;
import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hexagonal application service orchestrating FAPI 2.0 + DPoP loan operations with durable
 * idempotency ({@link IdempotencyStore}) and CloudEvents 1.0 audit logging ({@link OutboxPublishPort}).
 */
@Service
public class LoanOrchestrationService {

    public static final String EVENT_LOAN_CREATED = "evt.msf.loan.created.v1";
    public static final String EVENT_LOAN_REPAYMENT_PROCESSED = "evt.msf.loan.repayment-processed.v1";
    public static final String EVENT_LOAN_WATERFALL_ALLOCATED = "evt.msf.loan.waterfall-allocated.v1";
    public static final String EVENT_LOAN_AUDIT = "evt.msf.loan.audit.v1";
    private static final String LOAN_GATEWAY_MANDATE_REF = "loan-controller-gateway";
    private static final String EVENT_SOURCE = "urn:masrufi:msf:loans";
    private static final Map<String, String> OPERATION_SCOPES = Map.of(
        "loan-create", "loan:create",
        "loan-repay", "loan:repay",
        "payment-process", "payment:process"
    );

    private static final Logger LOGGER = LoggerFactory.getLogger(LoanOrchestrationService.class);

    private final LoanService loanService;
    private final OutboxPublishPort outboxPublisher;
    private final AuditService auditService;
    private final PaymentAllocationWaterfallService waterfallService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final FinancialIdempotencyService financialIdempotencyService;

    @Autowired
    public LoanOrchestrationService(
        LoanService loanService,
        IdempotencyRepositoryPort idempotencyRepository,
        OutboxPublishPort outboxPublisher,
        AuditService auditService,
        ObjectProvider<PaymentAllocationWaterfallService> waterfallServiceProvider,
        ObjectProvider<FinancialIdempotencyService> idempotencyServiceProvider,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider
    ) {
        this(
            loanService,
            idempotencyRepository,
            outboxPublisher,
            auditService,
            waterfallServiceProvider != null ? waterfallServiceProvider.getIfAvailable() : null,
            idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
            objectMapper,
            clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }

    public LoanOrchestrationService(
        LoanService loanService,
        IdempotencyRepositoryPort idempotencyRepository,
        OutboxPublishPort outboxPublisher,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this(
            loanService,
            idempotencyRepository,
            outboxPublisher,
            AuditService.inMemoryBacked(outboxPublisher, objectMapper, clock),
            null,
            null,
            objectMapper,
            clock
        );
    }

    public LoanOrchestrationService(
        LoanService loanService,
        IdempotencyRepositoryPort idempotencyRepository,
        OutboxPublishPort outboxPublisher,
        AuditService auditService,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this(loanService, idempotencyRepository, outboxPublisher, auditService, null, null, objectMapper, clock);
    }

    public LoanOrchestrationService(
        LoanService loanService,
        IdempotencyRepositoryPort idempotencyRepository,
        OutboxPublishPort outboxPublisher,
        AuditService auditService,
        PaymentAllocationWaterfallService waterfallService,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this(loanService, idempotencyRepository, outboxPublisher, auditService, waterfallService, null, objectMapper, clock);
    }

    private LoanOrchestrationService(
        LoanService loanService,
        IdempotencyRepositoryPort idempotencyRepository,
        OutboxPublishPort outboxPublisher,
        AuditService auditService,
        PaymentAllocationWaterfallService waterfallService,
        FinancialIdempotencyService financialIdempotencyService,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this.loanService = Objects.requireNonNull(loanService, "loanService must not be null");
        this.outboxPublisher = Objects.requireNonNull(outboxPublisher, "outboxPublisher must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.waterfallService = waterfallService != null
            ? waterfallService
            : new PaymentAllocationWaterfallService(new PaymentWaterfallProperties(), this.clock);
        if (financialIdempotencyService != null) {
            this.financialIdempotencyService = financialIdempotencyService;
        } else {
            IdempotencyProperties defaultProps = new IdempotencyProperties();
            defaultProps.setRequireDurableStore(true);
            this.financialIdempotencyService = new FinancialIdempotencyService(
                defaultProps,
                Objects.requireNonNull(idempotencyRepository, "idempotencyRepository must not be null"),
                this.objectMapper,
                this.clock
            );
        }
    }

    @Transactional
    public LoanSummaryResponse createLoan(
        String idempotencyKey,
        String fapiInteractionId,
        String fapiAuthDate,
        String customerIpAddress,
        String traceparent,
        String principalId,
        CreateLoanRequest request
    ) {
        String normalizedKey = financialIdempotencyService.validateIdempotencyKey(idempotencyKey);
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String currency = request.currency().trim().toUpperCase(Locale.ROOT);
        String fp = FinancialIdempotencyService.fingerprint(
            "loan:create:" + principalId + "|" + request.lenderId().trim() + "|" + request.borrowerId().trim()
                + "|" + request.asset().type().trim() + "|" + request.asset().ticker().trim()
                + "|" + request.asset().quantity().stripTrailingZeros().toPlainString()
                + "|" + request.principalAmount().stripTrailingZeros().toPlainString() + "|" + currency
                + "|" + request.repaymentDate() + "|" + request.purpose().trim()
        );

        return financialIdempotencyService.executeFinancialOperation(
            "loan:create",
            principalId,
            normalizedKey,
            fp,
            LoanSummaryResponse.class,
            () -> {
                Instant now = clock.instant();
                QardHassanLoan.Asset asset = new QardHassanLoan.Asset(
                    request.asset().type().trim(),
                    request.asset().ticker().trim(),
                    request.asset().quantity()
                );
                Money principal = new Money(request.principalAmount(), currency);
                LoanSummary summary = loanService.createLoan(new CreateLoanCommand(
                    request.lenderId(),
                    request.borrowerId(),
                    asset,
                    principal,
                    request.repaymentDate(),
                    request.purpose(),
                    fapiInteractionId
                ));
                LoanSummaryResponse response = LoanSummaryResponse.from(summary);

                Map<String, Object> domainPayload = new LinkedHashMap<>();
                domainPayload.put("loanId", response.loanId());
                domainPayload.put("lenderId", response.lenderId());
                domainPayload.put("borrowerId", response.borrowerId());
                domainPayload.put("principalAmount", response.principalAmount().amount());
                domainPayload.put("currency", response.principalAmount().currency());
                domainPayload.put("repaymentDate", response.repaymentDate().toString());
                domainPayload.put("status", response.status().name());
                domainPayload.put("occurredAt", now.toString());
                publishOutbox(EVENT_LOAN_CREATED, response.loanId(), validTraceparent, now, domainPayload);

                emitAuditEvent(
                    "LOAN_CREATED",
                    response.loanId(),
                    principalId,
                    fapiInteractionId,
                    fapiAuthDate,
                    customerIpAddress,
                    validTraceparent,
                    now
                );
                LOGGER.info(
                    "LOAN_CREATED loanId={} principalId={} fapiInteractionId={} currency={}",
                    response.loanId(),
                    principalId,
                    fapiInteractionId,
                    currency
                );
                return response;
            }
        );
    }

    @Transactional
    public LoanSummaryResponse getLoan(
        String loanId,
        String principalId,
        boolean privilegedRole,
        String fapiInteractionId,
        String fapiAuthDate,
        String customerIpAddress,
        String traceparent
    ) {
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        try {
            LoanSummary summary = loanService.getLoan(loanId, principalId, privilegedRole, fapiInteractionId);
            LoanSummaryResponse response = LoanSummaryResponse.from(summary);
            auditService.logDataAccess(
                "LOAN_ACCESSED",
                response.loanId(),
                principalId,
                customerIpAddress,
                fapiInteractionId,
                validTraceparent
            );
            return response;
        } catch (UnauthorizedLoanAccessException ex) {
            auditService.logSecurityViolation(
                "LOAN_ACCESS_DENIED",
                "Unauthorized loan access on " + loanId + ": " + ex.getMessage(),
                principalId,
                customerIpAddress,
                fapiInteractionId,
                null,
                validTraceparent
            );
            throw ex;
        }
    }

    @Transactional
    public List<LoanSummaryResponse> getLoansByBorrower(
        String borrowerId,
        String principalId,
        boolean privilegedRole,
        String fapiInteractionId,
        String fapiAuthDate,
        String customerIpAddress,
        String traceparent
    ) {
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String trimmedBorrowerId = borrowerId == null ? "unknown" : borrowerId.trim();
        try {
            List<LoanSummaryResponse> loans = loanService.getLoansByBorrower(
                borrowerId,
                principalId,
                privilegedRole,
                fapiInteractionId
            ).stream().map(LoanSummaryResponse::from).toList();

            auditService.logDataAccess(
                "BORROWER_LOANS_LISTED",
                trimmedBorrowerId,
                principalId,
                customerIpAddress,
                fapiInteractionId,
                validTraceparent
            );
            return loans;
        } catch (UnauthorizedLoanAccessException ex) {
            auditService.logSecurityViolation(
                "LOAN_ACCESS_DENIED",
                "Unauthorized borrower loan list on " + trimmedBorrowerId + ": " + ex.getMessage(),
                principalId,
                customerIpAddress,
                fapiInteractionId,
                null,
                validTraceparent
            );
            throw ex;
        }
    }

    @Transactional
    public LoanPaymentHistoryResponse getLoanPaymentHistory(
        String loanId,
        String principalId,
        boolean privilegedRole,
        String fapiInteractionId,
        String customerIpAddress,
        String traceparent
    ) {
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        try {
            LoanSummary summary = loanService.getLoan(loanId, principalId, privilegedRole, fapiInteractionId);
            List<LoanPaymentReceiptResponse> payments = outboxPublisher.findByCaseId(summary.loanId()).stream()
                .filter(ev -> EVENT_LOAN_REPAYMENT_PROCESSED.equals(ev.ceType()))
                .map(ev -> toHistoryReceipt(summary.loanId(), ev))
                .toList();
            auditService.logDataAccess(
                "LOAN_PAYMENT_HISTORY_ACCESSED",
                summary.loanId(),
                principalId,
                customerIpAddress,
                fapiInteractionId,
                validTraceparent
            );
            return LoanPaymentHistoryResponse.from(summary.loanId(), summary.principalAmount().getCurrency(), payments);
        } catch (UnauthorizedLoanAccessException ex) {
            auditService.logSecurityViolation(
                "LOAN_ACCESS_DENIED",
                "Unauthorized loan payment history access on " + loanId + ": " + ex.getMessage(),
                principalId,
                customerIpAddress,
                fapiInteractionId,
                null,
                validTraceparent
            );
            throw ex;
        }
    }

    private LoanPaymentReceiptResponse toHistoryReceipt(String loanId, MurabahaOutboxEvent ev) {
        try {
            JsonNode node = objectMapper.readTree(ev.payloadJson());
            String currency = node.path("currency").asText();
            BigDecimal amount = node.path("amount").decimalValue();
            BigDecimal principalApplied = node.path("principalApplied").decimalValue();
            BigDecimal voluntaryHiba = node.path("voluntaryHiba").decimalValue();
            BigDecimal remainingBalance = node.path("remainingBalance").decimalValue();
            Instant occurredAt = Instant.parse(node.path("occurredAt").asText(ev.ceTime().toString()));
            return new LoanPaymentReceiptResponse(
                node.path("paymentId").asText(),
                loanId,
                node.path("payerId").asText(),
                new MoneyDto(amount, currency),
                new PaymentAllocationDto(
                    new MoneyDto(principalApplied, currency),
                    new MoneyDto(voluntaryHiba, currency),
                    new MoneyDto(remainingBalance, currency)
                ),
                null,
                null,
                null,
                PaymentReceipt.PaymentStatus.COMPLETED,
                occurredAt
            );
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize persisted repayment outbox event", ex);
        }
    }

    @Transactional(noRollbackFor = UnauthorizedLoanAccessException.class)
    public LoanPaymentReceiptResponse processRepayment(
        String loanId,
        String idempotencyKey,
        String fapiInteractionId,
        String fapiAuthDate,
        String customerIpAddress,
        String traceparent,
        String principalId,
        boolean privilegedRole,
        ProcessLoanPaymentRequest request
    ) {
        String normalizedLoanId = requireNonBlank(loanId, "loanId");
        String normalizedPayerId = requireNonBlank(request.payerId(), "payerId");
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        if (!privilegedRole && !Objects.equals(principalId, normalizedPayerId)) {
            emitAuditEvent(
                "LOAN_REPAYMENT_DENIED",
                normalizedLoanId,
                principalId,
                fapiInteractionId,
                fapiAuthDate,
                customerIpAddress,
                validTraceparent,
                clock.instant()
            );
            LOGGER.warn(
                "LOAN_REPAYMENT_BOLA_DENIED loanId={} principalId={} fapiInteractionId={}",
                normalizedLoanId,
                principalId,
                fapiInteractionId
            );
            throw new UnauthorizedLoanAccessException(
                principalId,
                normalizedLoanId,
                "Actor is not authorized to submit repayment on behalf of another payer"
            );
        }

        String normalizedKey = financialIdempotencyService.validateIdempotencyKey(idempotencyKey);
        String currency = request.currency().trim().toUpperCase(Locale.ROOT);
        String normalizedReference = request.paymentReference() == null ? "" : request.paymentReference().trim();
        String fp = FinancialIdempotencyService.fingerprint(
            "loan:repay:" + principalId + "|" + normalizedLoanId + "|" + normalizedPayerId
                + "|" + request.amount().stripTrailingZeros().toPlainString() + "|" + currency
                + "|" + normalizedReference
        );

        return financialIdempotencyService.executeFinancialOperation(
            "loan:repay",
            principalId,
            normalizedKey,
            fp,
            LoanPaymentReceiptResponse.class,
            () -> {
                Instant now = clock.instant();
                Money paymentMoney = new Money(request.amount(), currency);
                PaymentAllocation allocation = loanService.applyRepayment(
                    normalizedLoanId,
                    normalizedPayerId,
                    paymentMoney,
                    privilegedRole,
                    fapiInteractionId
                );
                LoanPaymentReceiptResponse response = new LoanPaymentReceiptResponse(
                    UUID.randomUUID().toString(),
                    normalizedLoanId,
                    normalizedPayerId,
                    MoneyDto.from(paymentMoney),
                    PaymentAllocationDto.from(allocation),
                    normalizedKey,
                    fapiInteractionId,
                    normalizedReference,
                    PaymentReceipt.PaymentStatus.COMPLETED,
                    now
                );

                Map<String, Object> domainPayload = new LinkedHashMap<>();
                domainPayload.put("paymentId", response.paymentId());
                domainPayload.put("loanId", response.loanId());
                domainPayload.put("payerId", response.payerId());
                domainPayload.put("amount", response.amount().amount());
                domainPayload.put("currency", response.amount().currency());
                domainPayload.put("principalApplied", response.allocation().principalApplied().amount());
                domainPayload.put("voluntaryHiba", response.allocation().voluntaryHiba().amount());
                domainPayload.put("remainingBalance", response.allocation().remainingBalanceAfterPayment().amount());
                domainPayload.put("occurredAt", now.toString());
                publishOutbox(
                    EVENT_LOAN_REPAYMENT_PROCESSED,
                    response.loanId(),
                    validTraceparent,
                    now,
                    domainPayload
                );

                emitAuditEvent(
                    "LOAN_REPAYMENT_PROCESSED",
                    response.loanId(),
                    principalId,
                    fapiInteractionId,
                    fapiAuthDate,
                    customerIpAddress,
                    validTraceparent,
                    now
                );
                LOGGER.info(
                    "LOAN_REPAYMENT_PROCESSED paymentId={} loanId={} principalId={} fapiInteractionId={} currency={}",
                    response.paymentId(),
                    response.loanId(),
                    principalId,
                    fapiInteractionId,
                    currency
                );
                return response;
            }
        );
    }

    @Transactional(noRollbackFor = UnauthorizedLoanAccessException.class)
    public WaterfallAllocationResult processWaterfallPayment(
        PaymentWaterfallCommand command,
        String fapiAuthDate,
        String customerIpAddress,
        String traceparent,
        String principalId,
        boolean privilegedRole
    ) {
        if (command == null) {
            throw new PaymentValidationException("PaymentWaterfallCommand must not be null.");
        }
        String normalizedLoanId = requireNonBlank(command.loanId(), "loanId");
        String normalizedPayerId = requireNonBlank(command.payerId(), "payerId");
        String fapiInteractionId = requireNonBlank(command.fapiInteractionId(), "X-FAPI-Interaction-ID");
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        if (!privilegedRole && !Objects.equals(principalId, normalizedPayerId)) {
            emitAuditEvent(
                "LOAN_REPAYMENT_DENIED",
                normalizedLoanId,
                principalId,
                fapiInteractionId,
                fapiAuthDate,
                customerIpAddress,
                validTraceparent,
                clock.instant()
            );
            throw new UnauthorizedLoanAccessException(
                principalId,
                normalizedLoanId,
                "Actor is not authorized to submit waterfall payment on behalf of another payer"
            );
        }

        // Enforce loan existence, BOLA check, currency match, and Qard Hassan zero-riba invariants
        loanService.validateLoanForWaterfall(
            normalizedLoanId,
            principalId,
            privilegedRole,
            fapiInteractionId,
            command.accountMode(),
            command.paymentAmount(),
            command.accruedInterestDue(),
            command.principalDue()
        );

        String normalizedKey = financialIdempotencyService.validateIdempotencyKey(command.idempotencyKey());
        String fp = waterfallFingerprint(principalId, normalizedLoanId, normalizedPayerId, command);

        return financialIdempotencyService.executeResourceScopedOperation(
            "loan:waterfall",
            normalizedLoanId,
            normalizedKey,
            fp,
            WaterfallAllocationResult.class,
            () -> {
                Instant now = clock.instant();
                loanService.validateWaterfallPrincipalDue(normalizedLoanId, command.principalDue());
                WaterfallAllocationResult result = waterfallService.allocatePayment(command);

                if (result.principalApplied().getAmount().compareTo(BigDecimal.ZERO) > 0) {
                    loanService.applyWaterfallPrincipalRepayment(
                        normalizedLoanId,
                        result.principalApplied(),
                        fapiInteractionId
                    );
                }

                Map<String, Object> domainPayload = new LinkedHashMap<>();
                domainPayload.put("allocationId", result.allocationId());
                domainPayload.put("loanId", result.loanId());
                domainPayload.put("payerId", result.payerId());
                domainPayload.put("accountMode", command.accountMode().name());
                domainPayload.put("paymentAmount", result.paymentAmount().getAmount());
                domainPayload.put("currency", result.paymentAmount().getCurrency());
                domainPayload.put("feesApplied", result.feesApplied().getAmount());
                domainPayload.put("charityAmountRouted", result.charityAmountRouted().getAmount());
                domainPayload.put("charityRouted", result.lateFeeAssessment().charityRouted());
                domainPayload.put("interestApplied", result.interestApplied().getAmount());
                domainPayload.put("principalApplied", result.principalApplied().getAmount());
                domainPayload.put("unappliedExcess", result.unappliedExcess().getAmount());
                domainPayload.put("totalRemainingBalance", result.totalRemainingBalance().getAmount());
                domainPayload.put("partialPayment", result.partialPayment());
                domainPayload.put("tilaCompliant", result.compliance().tilaCompliant());
                domainPayload.put("respaCompliant", result.compliance().respaCompliant());
                domainPayload.put("fdcpaCompliant", result.compliance().fdcpaCompliant());
                domainPayload.put("occurredAt", now.toString());
                publishOutbox(
                    EVENT_LOAN_WATERFALL_ALLOCATED,
                    result.loanId(),
                    validTraceparent,
                    now,
                    domainPayload
                );

                emitAuditEvent(
                    "LOAN_WATERFALL_ALLOCATED",
                    result.loanId(),
                    principalId,
                    fapiInteractionId,
                    fapiAuthDate,
                    customerIpAddress,
                    validTraceparent,
                    now
                );
                return result;
            }
        );
    }

    private static String waterfallFingerprint(
        String principalId,
        String normalizedLoanId,
        String normalizedPayerId,
        PaymentWaterfallCommand command
    ) {
        String currency = command.paymentAmount().getCurrency().trim().toUpperCase(Locale.ROOT);
        String normalizedReference = command.paymentReference() == null ? "" : command.paymentReference().trim();
        String transferDays = command.servicingTransferDaysElapsed() == null
            ? "null"
            : command.servicingTransferDaysElapsed().toString();
        String penaltyApr = command.contractPenaltyApr() == null
            ? "null"
            : command.contractPenaltyApr().stripTrailingZeros().toPlainString();
        return IdempotencyStore.fingerprint(
            "loan:waterfall:" + principalId
                + "|" + normalizedLoanId
                + "|" + normalizedPayerId
                + "|" + command.paymentAmount().getAmount().stripTrailingZeros().toPlainString()
                + "|" + currency
                + "|" + command.existingFeesDue().getAmount().stripTrailingZeros().toPlainString()
                + "|" + command.accruedInterestDue().getAmount().stripTrailingZeros().toPlainString()
                + "|" + command.principalDue().getAmount().stripTrailingZeros().toPlainString()
                + "|" + command.overdueInstallmentAmount().getAmount().stripTrailingZeros().toPlainString()
                + "|" + command.daysPastDue()
                + "|" + command.accountMode().name()
                + "|" + command.feeAuthorizedByAgreement()
                + "|" + command.activeValidationDispute()
                + "|" + transferDays
                + "|" + command.paymentReceivedDate()
                + "|" + command.creditedDate()
                + "|" + penaltyApr
                + "|" + normalizedReference
        );
    }

    private void emitAuditEvent(
        String action,
        String subjectEntityId,
        String principalId,
        String fapiInteractionId,
        String fapiAuthDate,
        String customerIpAddress,
        String traceparent,
        Instant occurredAt
    ) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("fapiAuthDatePresent", fapiAuthDate != null && !fapiAuthDate.isBlank());
        extra.put("customerIpPresent", customerIpAddress != null && !customerIpAddress.isBlank());
        String outcome = "LOAN_REPAYMENT_DENIED".equals(action)
            ? AuditService.OUTCOME_DENIED
            : AuditService.OUTCOME_ALLOWED;
        auditService.recordUnifiedAudit(
            EVENT_LOAN_AUDIT,
            EVENT_SOURCE,
            LOAN_GATEWAY_MANDATE_REF,
            action,
            subjectEntityId,
            principalId,
            customerIpAddress,
            fapiInteractionId,
            null,
            traceparent,
            outcome,
            "Loan operation: " + action,
            extra
        );
    }

    private void publishOutbox(
        String ceType,
        String partitionKey,
        String traceparent,
        Instant now,
        Map<String, Object> payload
    ) {
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize loan outbox event payload", ex);
        }
        outboxPublisher.publish(new MurabahaOutboxEvent(
            "ce-" + UUID.randomUUID(),
            ceType,
            MurabahaJourneyService.CLOUD_EVENTS_SPEC,
            EVENT_SOURCE,
            now,
            traceparent,
            LOAN_GATEWAY_MANDATE_REF,
            MurabahaJourneyService.TOPIC_ISLAMIC_EVENTS,
            partitionKey,
            payloadJson,
            null
        ));
    }

    @Transactional(readOnly = true)
    public Optional<FinancialIdempotencyService.IdempotencyRecordSummary> lookupIdempotencyRecord(
        String operationSlug,
        String principalId,
        String idempotencyKey
    ) {
        String normalizedSlug = requireNonBlank(operationSlug, "operation").toLowerCase(Locale.ROOT);
        String internalOperation = OPERATION_SCOPES.get(normalizedSlug);
        if (internalOperation == null) {
            throw new PaymentValidationException("Unsupported idempotency operation: " + normalizedSlug);
        }
        return financialIdempotencyService.lookupRecord(internalOperation, principalId, idempotencyKey);
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new PaymentValidationException(fieldName + " must not be blank.");
        }
        return value.trim();
    }
}
