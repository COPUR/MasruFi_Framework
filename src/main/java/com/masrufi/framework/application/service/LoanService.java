package com.masrufi.framework.application.service;

import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.waterfall.WaterfallAccountMode;
import com.masrufi.framework.domain.common.Money;
import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import com.masrufi.framework.infrastructure.persistence.QardHassanLoanRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/**
 * Application service encapsulating loan lifecycle operations and access control
 * for Sharia-compliant Qard Hassan loans, designed for integration with SecureLoanController.
 */
@Service
@Transactional(readOnly = true)
public class LoanService {

    private static final Logger LOGGER = LoggerFactory.getLogger(LoanService.class);
    private static final int MAX_HEADER_LENGTH = IdempotencyProperties.DEFAULT_MAX_KEY_LENGTH;

    private final QardHassanLoanRepository loanRepository;
    private final Clock clock;

    @Autowired
    public LoanService(QardHassanLoanRepository loanRepository) {
        this(loanRepository, Clock.systemUTC());
    }

    LoanService(QardHassanLoanRepository loanRepository, Clock clock) {
        if (loanRepository == null) {
            throw new IllegalArgumentException("loanRepository must not be null");
        }
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.loanRepository = loanRepository;
        this.clock = clock;
    }

    @Transactional
    public LoanSummary createLoan(CreateLoanCommand command) {
        if (command == null) {
            throw new PaymentValidationException("CreateLoanCommand must not be null.");
        }
        String fapiId = requireValidHeader(command.fapiInteractionId(), "X-FAPI-Interaction-ID");
        String lenderId = requireNonBlank(command.lenderId(), "lenderId");
        String borrowerId = requireNonBlank(command.borrowerId(), "borrowerId");
        if (lenderId.equals(borrowerId)) {
            throw new PaymentValidationException("Lender and borrower must be distinct actors.");
        }
        if (command.asset() == null) {
            throw new PaymentValidationException("Loan asset must not be null.");
        }
        if (command.principalAmount() == null
                || command.principalAmount().getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new PaymentValidationException("Principal amount must be strictly positive.");
        }
        if (command.repaymentDate() == null) {
            throw new PaymentValidationException("Repayment date must not be null.");
        }
        if (command.repaymentDate().isBefore(LocalDate.now(clock))) {
            throw new PaymentValidationException("Repayment date must not be in the past.");
        }
        String purpose = requireNonBlank(command.purpose(), "purpose");

        QardHassanLoan loan = new QardHassanLoan(
                lenderId,
                borrowerId,
                command.asset(),
                command.principalAmount(),
                command.repaymentDate(),
                purpose
        );
        QardHassanLoan saved = loanRepository.save(loan);

        LOGGER.info("Loan created loanId={} fapiInteractionId={} currency={}",
                saved.getId(), fapiId, saved.getPrincipalAmount().getCurrency());
        return toSummary(saved);
    }

    public LoanSummary getLoan(
            String loanId,
            String requestingActorId,
            boolean privilegedRole,
            String fapiInteractionId
    ) {
        String fapiId = requireValidHeader(fapiInteractionId, "X-FAPI-Interaction-ID");
        String normalizedLoanId = requireNonBlank(loanId, "loanId");
        String actorId = requireNonBlank(requestingActorId, "requestingActorId");

        QardHassanLoan loan = loanRepository.findById(normalizedLoanId)
                .orElseThrow(() -> new LoanNotFoundException(normalizedLoanId));

        if (!privilegedRole && !actorId.equals(loan.getBorrowerId()) && !actorId.equals(loan.getLenderId())) {
            LOGGER.warn("Unauthorized loan access loanId={} fapiInteractionId={}", normalizedLoanId, fapiId);
            throw new UnauthorizedLoanAccessException(
                    actorId,
                    normalizedLoanId,
                    "Actor is not authorized to access loan: " + normalizedLoanId
            );
        }
        return toSummary(loan);
    }

    public List<LoanSummary> getLoansByBorrower(
            String borrowerId,
            String requestingActorId,
            boolean privilegedRole,
            String fapiInteractionId
    ) {
        requireValidHeader(fapiInteractionId, "X-FAPI-Interaction-ID");
        String normalizedBorrowerId = requireNonBlank(borrowerId, "borrowerId");
        String actorId = requireNonBlank(requestingActorId, "requestingActorId");

        if (!privilegedRole && !normalizedBorrowerId.equals(actorId)) {
            throw new UnauthorizedLoanAccessException(
                    actorId,
                    normalizedBorrowerId,
                    "Actor is not authorized to view loans for borrower: " + normalizedBorrowerId
            );
        }

        return loanRepository.findByBorrowerId(normalizedBorrowerId)
                .stream()
                .map(this::toSummary)
                .toList();
    }

    public List<LoanSummary> getLoansByLender(
            String lenderId,
            String requestingActorId,
            boolean privilegedRole,
            String fapiInteractionId
    ) {
        requireValidHeader(fapiInteractionId, "X-FAPI-Interaction-ID");
        String normalizedLenderId = requireNonBlank(lenderId, "lenderId");
        String actorId = requireNonBlank(requestingActorId, "requestingActorId");

        if (!privilegedRole && !normalizedLenderId.equals(actorId)) {
            throw new UnauthorizedLoanAccessException(
                    actorId,
                    normalizedLenderId,
                    "Actor is not authorized to view loans for lender: " + normalizedLenderId
            );
        }

        return loanRepository.findByLenderId(normalizedLenderId)
                .stream()
                .map(this::toSummary)
                .toList();
    }

    public Money getRemainingBalance(
            String loanId,
            String requestingActorId,
            boolean privilegedRole,
            String fapiInteractionId
    ) {
        return getLoan(loanId, requestingActorId, privilegedRole, fapiInteractionId).remainingBalance();
    }

    @Transactional
    public PaymentAllocation applyRepayment(
            String loanId,
            String payerId,
            Money amount,
            boolean privilegedRole,
            String fapiInteractionId
    ) {
        String fapiId = requireValidHeader(fapiInteractionId, "X-FAPI-Interaction-ID");
        String normalizedLoanId = requireNonBlank(loanId, "loanId");
        String normalizedPayerId = requireNonBlank(payerId, "payerId");

        if (amount == null || amount.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new PaymentValidationException("Repayment amount must be strictly positive.");
        }

        QardHassanLoan loan = loanRepository.findById(normalizedLoanId)
                .orElseThrow(() -> new LoanNotFoundException(normalizedLoanId));

        if (!privilegedRole && !normalizedPayerId.equals(loan.getBorrowerId())) {
            LOGGER.warn("Unauthorized repayment attempt loanId={} fapiInteractionId={}", normalizedLoanId, fapiId);
            throw new UnauthorizedLoanAccessException(
                    normalizedPayerId,
                    normalizedLoanId,
                    "Actor is not authorized to repay loan: " + normalizedLoanId
            );
        }

        String loanCurrency = loan.getPrincipalAmount().getCurrency();
        if (!loanCurrency.equals(amount.getCurrency())) {
            throw new PaymentValidationException(
                    "Payment currency " + amount.getCurrency() + " does not match loan currency " + loanCurrency + "."
            );
        }

        Money remainingBefore = loan.getRemainingBalance();
        Money principalApplied;
        Money voluntaryHiba;

        if (remainingBefore.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            principalApplied = Money.ofZero(loanCurrency);
            voluntaryHiba = amount;
        } else if (amount.getAmount().compareTo(remainingBefore.getAmount()) <= 0) {
            principalApplied = amount;
            voluntaryHiba = Money.ofZero(loanCurrency);
        } else {
            principalApplied = remainingBefore;
            voluntaryHiba = amount.subtract(remainingBefore);
        }

        loan.repay(amount);
        QardHassanLoan saved = loanRepository.save(loan);

        LOGGER.info("Repayment applied loanId={} fapiInteractionId={} currency={}",
                saved.getId(), fapiId, loanCurrency);

        return new PaymentAllocation(principalApplied, voluntaryHiba, saved.getRemainingBalance());
    }

    public LoanSummary validateLoanForWaterfall(
            String loanId,
            String requestingActorId,
            boolean privilegedRole,
            String fapiInteractionId,
            WaterfallAccountMode accountMode,
            Money paymentAmount,
            Money accruedInterestDue,
            Money principalDue
    ) {
        requireValidHeader(fapiInteractionId, "X-FAPI-Interaction-ID");
        String normalizedLoanId = requireNonBlank(loanId, "loanId");
        String actorId = requireNonBlank(requestingActorId, "requestingActorId");

        QardHassanLoan loan = loanRepository.findById(normalizedLoanId)
                .orElseThrow(() -> new LoanNotFoundException(normalizedLoanId));

        if (!privilegedRole && !actorId.equals(loan.getBorrowerId()) && !actorId.equals(loan.getLenderId())) {
            throw new UnauthorizedLoanAccessException(
                    actorId,
                    normalizedLoanId,
                    "Actor is not authorized to access loan: " + normalizedLoanId
            );
        }
        if (accountMode != WaterfallAccountMode.SHARIA_ZERO_RIBA) {
            throw new PaymentValidationException(
                    "Qard Hassan loans strictly enforce SHARIA_ZERO_RIBA mode; " + accountMode + " is prohibited."
            );
        }
        String loanCurrency = loan.getPrincipalAmount().getCurrency();
        if (paymentAmount == null || !loanCurrency.equals(paymentAmount.getCurrency())) {
            String actualCurrency = paymentAmount == null ? "null" : paymentAmount.getCurrency();
            throw new PaymentValidationException(
                    "Payment currency " + actualCurrency + " does not match loan currency " + loanCurrency + "."
            );
        }
        try {
            loan.assertZeroRibaWaterfallEligibility(accruedInterestDue, null);
        } catch (IllegalArgumentException ex) {
            throw new PaymentValidationException(ex.getMessage());
        }
        return toSummary(loan);
    }

    public void validateWaterfallPrincipalDue(String loanId, Money principalDue) {
        String normalizedLoanId = requireNonBlank(loanId, "loanId");
        QardHassanLoan loan = loanRepository.findById(normalizedLoanId)
                .orElseThrow(() -> new LoanNotFoundException(normalizedLoanId));
        try {
            loan.assertZeroRibaWaterfallEligibility(null, principalDue);
        } catch (IllegalArgumentException ex) {
            throw new PaymentValidationException(ex.getMessage());
        }
    }

    @Transactional
    public LoanSummary applyWaterfallPrincipalRepayment(
            String loanId,
            Money principalApplied,
            String fapiInteractionId
    ) {
        String fapiId = requireValidHeader(fapiInteractionId, "X-FAPI-Interaction-ID");
        String normalizedLoanId = requireNonBlank(loanId, "loanId");
        QardHassanLoan loan = loanRepository.findById(normalizedLoanId)
                .orElseThrow(() -> new LoanNotFoundException(normalizedLoanId));
        if (principalApplied == null || principalApplied.getAmount().compareTo(BigDecimal.ZERO) == 0) {
            return toSummary(loan);
        }
        if (principalApplied.getAmount().compareTo(BigDecimal.ZERO) < 0) {
            throw new PaymentValidationException("principalApplied must not be negative.");
        }
        String loanCurrency = loan.getPrincipalAmount().getCurrency();
        if (!loanCurrency.equals(principalApplied.getCurrency())) {
            throw new PaymentValidationException(
                    "Principal applied currency " + principalApplied.getCurrency()
                            + " does not match loan currency " + loanCurrency + "."
            );
        }
        loan.repay(principalApplied);
        QardHassanLoan saved = loanRepository.save(loan);
        LOGGER.info("Waterfall principal repayment applied loanId={} amount={} fapiInteractionId={}",
                saved.getId(), principalApplied, fapiId);
        return toSummary(saved);
    }

    LoanSummary toSummary(QardHassanLoan loan) {
        Money remaining = loan.getRemainingBalance();
        int balanceComparison = remaining.getAmount().compareTo(BigDecimal.ZERO);
        LoanSummary.LoanStatus status;
        if (balanceComparison > 0) {
            status = LoanSummary.LoanStatus.ACTIVE;
        } else if (balanceComparison == 0) {
            status = LoanSummary.LoanStatus.PAID_OFF;
        } else {
            status = LoanSummary.LoanStatus.OVERPAID_WITH_HIBA;
        }

        return new LoanSummary(
                loan.getId(),
                loan.getLenderId(),
                loan.getBorrowerId(),
                loan.getPrincipalAmount(),
                loan.getAmountRepaid(),
                remaining,
                loan.getRepaymentDate(),
                loan.getPurpose(),
                status
        );
    }

    static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.trim().isEmpty()) {
            throw new PaymentValidationException(fieldName + " must not be blank.");
        }
        return value.trim();
    }

    static String requireValidHeader(String value, String headerName) {
        String normalized = requireNonBlank(value, headerName);
        if (normalized.length() > MAX_HEADER_LENGTH) {
            throw new PaymentValidationException(headerName + " exceeds maximum length of " + MAX_HEADER_LENGTH + ".");
        }
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (Character.isISOControl(c)) {
                throw new PaymentValidationException(headerName + " contains invalid control characters.");
            }
        }
        return normalized;
    }
}
