package com.masrufi.framework.application.service;

import com.masrufi.framework.domain.common.Money;
import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import com.masrufi.framework.infrastructure.persistence.QardHassanLoanRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LoanServiceTest {

    private static final String FAPI_ID = "fapi-interaction-001";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate FUTURE_DATE = LocalDate.of(2027, 3, 3);

    private QardHassanLoanRepository repository;
    private LoanService loanService;

    @BeforeEach
    void setUp() {
        repository = InMemoryQardHassanLoanRepository.create();
        loanService = new LoanService(repository, FIXED_CLOCK);
    }

    @Test
    void shouldCreateLoanSuccessfullyAndAssignId() {
        LoanSummary summary = loanService.createLoan(sampleCommand());

        assertNotNull(summary.loanId());
        assertFalse(summary.loanId().isBlank());
        assertEquals("lender-1", summary.lenderId());
        assertEquals("borrower-1", summary.borrowerId());
        assertEquals(new Money(new BigDecimal("1000.00"), "USD"), summary.principalAmount());
        assertEquals(Money.ofZero("USD"), summary.amountRepaid());
        assertEquals(new Money(new BigDecimal("1000.00"), "USD"), summary.remainingBalance());
        assertEquals(FUTURE_DATE, summary.repaymentDate());
        assertEquals("Education tuition", summary.purpose());
        assertEquals(LoanSummary.LoanStatus.ACTIVE, summary.status());
    }

    @Test
    void shouldRejectInvalidCreateLoanCommands() {
        QardHassanLoan.Asset asset = sampleAsset();
        Money principal = new Money(new BigDecimal("500.00"), "USD");

        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(null));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", asset, principal, FUTURE_DATE, "Tuition", " ")));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", asset, principal, FUTURE_DATE, "Tuition", "bad\nid")));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", asset, principal, FUTURE_DATE, "Tuition", "x".repeat(129))));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("same-actor", "same-actor", asset, principal, FUTURE_DATE, "Tuition", FAPI_ID)));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", null, principal, FUTURE_DATE, "Tuition", FAPI_ID)));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", asset, null, FUTURE_DATE, "Tuition", FAPI_ID)));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", asset, Money.ofZero("USD"), FUTURE_DATE, "Tuition", FAPI_ID)));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", asset, principal, null, "Tuition", FAPI_ID)));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", asset, principal, LocalDate.of(2026, 12, 2), "Tuition", FAPI_ID)));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", asset, principal, FUTURE_DATE, "", FAPI_ID)));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand(null, "borrower-1", asset, principal, FUTURE_DATE, "Tuition", FAPI_ID)));
        assertThrows(PaymentValidationException.class, () -> loanService.createLoan(
                new CreateLoanCommand("lender-1", "borrower-1", asset, principal, FUTURE_DATE, "Tuition", null)));
    }

    @Test
    void shouldAllowTodayRepaymentDateAndMaxLengthFapiHeaderWithTrimming() {
        String maxHeader = "a".repeat(128);
        LoanSummary summary = loanService.createLoan(new CreateLoanCommand(
                "  lender-1  ",
                "  borrower-1  ",
                sampleAsset(),
                new Money(new BigDecimal("250.00"), "USD"),
                LocalDate.of(2026, 12, 3),
                "  Emergency aid  ",
                "  " + maxHeader + "  "
        ));

        assertEquals("lender-1", summary.lenderId());
        assertEquals("borrower-1", summary.borrowerId());
        assertEquals("Emergency aid", summary.purpose());
        assertEquals(LocalDate.of(2026, 12, 3), summary.repaymentDate());
    }

    @Test
    void shouldAuthorizeBorrowerLenderAndPrivilegedOfficerForGetLoan() {
        LoanSummary created = loanService.createLoan(sampleCommand());

        assertEquals(created.loanId(), loanService.getLoan(created.loanId(), "borrower-1", false, FAPI_ID).loanId());
        assertEquals(created.loanId(), loanService.getLoan(created.loanId(), "lender-1", false, FAPI_ID).loanId());
        assertEquals(created.loanId(), loanService.getLoan(created.loanId(), "officer-99", true, FAPI_ID).loanId());
    }

    @Test
    void shouldRejectUnauthorizedActorGettingLoan() {
        LoanSummary created = loanService.createLoan(sampleCommand());

        UnauthorizedLoanAccessException ex = assertThrows(
                UnauthorizedLoanAccessException.class,
                () -> loanService.getLoan(created.loanId(), "intruder-1", false, FAPI_ID)
        );
        assertEquals("intruder-1", ex.getActorId());
        assertEquals(created.loanId(), ex.getResourceId());
    }

    @Test
    void shouldThrowLoanNotFoundExceptionForUnknownLoan() {
        LoanNotFoundException ex = assertThrows(
                LoanNotFoundException.class,
                () -> loanService.getLoan("missing-loan-id", "borrower-1", false, FAPI_ID)
        );
        assertEquals("missing-loan-id", ex.getLoanId());
    }

    @Test
    void shouldListLoansByBorrowerAndLenderWithAuthorization() {
        LoanSummary first = loanService.createLoan(sampleCommand());
        loanService.createLoan(new CreateLoanCommand(
                "lender-2", "borrower-2", sampleAsset(), new Money(new BigDecimal("250.00"), "USD"),
                FUTURE_DATE, "Medical aid", FAPI_ID));

        List<LoanSummary> borrowerLoans = loanService.getLoansByBorrower("borrower-1", "borrower-1", false, FAPI_ID);
        assertEquals(1, borrowerLoans.size());
        assertEquals(first.loanId(), borrowerLoans.get(0).loanId());

        List<LoanSummary> lenderLoans = loanService.getLoansByLender("lender-1", "lender-1", false, FAPI_ID);
        assertEquals(1, lenderLoans.size());
        assertEquals(first.loanId(), lenderLoans.get(0).loanId());

        assertEquals(1, loanService.getLoansByBorrower("borrower-1", "officer-1", true, FAPI_ID).size());
        assertEquals(1, loanService.getLoansByLender("lender-1", "officer-1", true, FAPI_ID).size());

        assertThrows(UnauthorizedLoanAccessException.class,
                () -> loanService.getLoansByBorrower("borrower-1", "borrower-2", false, FAPI_ID));
        assertThrows(UnauthorizedLoanAccessException.class,
                () -> loanService.getLoansByLender("lender-1", "lender-2", false, FAPI_ID));
    }

    @Test
    void shouldReturnRemainingBalanceForAuthorizedActor() {
        LoanSummary created = loanService.createLoan(sampleCommand());

        Money remaining = loanService.getRemainingBalance(created.loanId(), "borrower-1", false, FAPI_ID);
        assertEquals(new Money(new BigDecimal("1000.00"), "USD"), remaining);
    }

    @Test
    void shouldApplyPartialFullAndPostPayoffHibaRepaymentsCorrectly() {
        LoanSummary created = loanService.createLoan(sampleCommand());

        PaymentAllocation partial = loanService.applyRepayment(
                created.loanId(), "borrower-1", new Money(new BigDecimal("400.00"), "USD"), false, FAPI_ID);
        assertEquals(new Money(new BigDecimal("400.00"), "USD"), partial.principalApplied());
        assertEquals(Money.ofZero("USD"), partial.voluntaryHiba());
        assertEquals(new Money(new BigDecimal("600.00"), "USD"), partial.remainingBalanceAfterPayment());
        assertEquals(LoanSummary.LoanStatus.ACTIVE,
                loanService.getLoan(created.loanId(), "borrower-1", false, FAPI_ID).status());

        PaymentAllocation payoff = loanService.applyRepayment(
                created.loanId(), "borrower-1", new Money(new BigDecimal("600.00"), "USD"), false, FAPI_ID);
        assertEquals(new Money(new BigDecimal("600.00"), "USD"), payoff.principalApplied());
        assertEquals(Money.ofZero("USD"), payoff.voluntaryHiba());
        assertEquals(Money.ofZero("USD"), payoff.remainingBalanceAfterPayment());
        assertEquals(LoanSummary.LoanStatus.PAID_OFF,
                loanService.getLoan(created.loanId(), "borrower-1", false, FAPI_ID).status());

        PaymentAllocation postPayoffGift = loanService.applyRepayment(
                created.loanId(), "borrower-1", new Money(new BigDecimal("50.00"), "USD"), false, FAPI_ID);
        assertEquals(Money.ofZero("USD"), postPayoffGift.principalApplied());
        assertEquals(new Money(new BigDecimal("50.00"), "USD"), postPayoffGift.voluntaryHiba());
        assertEquals(new Money(new BigDecimal("-50.00"), "USD"), postPayoffGift.remainingBalanceAfterPayment());
        assertEquals(LoanSummary.LoanStatus.OVERPAID_WITH_HIBA,
                loanService.getLoan(created.loanId(), "borrower-1", false, FAPI_ID).status());
    }

    @Test
    void shouldSplitSingleOverpaymentIntoPrincipalAndVoluntaryHiba() {
        LoanSummary created = loanService.createLoan(sampleCommand());

        PaymentAllocation allocation = loanService.applyRepayment(
                created.loanId(), "borrower-1", new Money(new BigDecimal("1150.00"), "USD"), false, FAPI_ID);
        assertEquals(new Money(new BigDecimal("1000.00"), "USD"), allocation.principalApplied());
        assertEquals(new Money(new BigDecimal("150.00"), "USD"), allocation.voluntaryHiba());
        assertEquals(new Money(new BigDecimal("-150.00"), "USD"), allocation.remainingBalanceAfterPayment());
    }

    @Test
    void shouldRejectInvalidRepayments() {
        LoanSummary created = loanService.createLoan(sampleCommand());

        assertThrows(PaymentValidationException.class, () -> loanService.applyRepayment(
                created.loanId(), "borrower-1", null, false, FAPI_ID));
        assertThrows(PaymentValidationException.class, () -> loanService.applyRepayment(
                created.loanId(), "borrower-1", Money.ofZero("USD"), false, FAPI_ID));
        assertThrows(PaymentValidationException.class, () -> loanService.applyRepayment(
                created.loanId(), "borrower-1", new Money(new BigDecimal("100.00"), "EUR"), false, FAPI_ID));
        assertThrows(UnauthorizedLoanAccessException.class, () -> loanService.applyRepayment(
                created.loanId(), "other-user", new Money(new BigDecimal("100.00"), "USD"), false, FAPI_ID));
        assertThrows(UnauthorizedLoanAccessException.class, () -> loanService.applyRepayment(
                created.loanId(), "lender-1", new Money(new BigDecimal("100.00"), "USD"), false, FAPI_ID));
        assertThrows(LoanNotFoundException.class, () -> loanService.applyRepayment(
                "non-existent", "borrower-1", new Money(new BigDecimal("100.00"), "USD"), false, FAPI_ID));
        assertThrows(PaymentValidationException.class, () -> loanService.applyRepayment(
                created.loanId(), "borrower-1", new Money(new BigDecimal("-10.00"), "USD"), false, FAPI_ID));

        PaymentAllocation privileged = loanService.applyRepayment(
                created.loanId(), "officer-1", new Money(new BigDecimal("100.00"), "USD"), true, FAPI_ID);
        assertEquals(new Money(new BigDecimal("100.00"), "USD"), privileged.principalApplied());
    }

    @Test
    void shouldValidateConstructorArguments() {
        assertThrows(IllegalArgumentException.class, () -> new LoanService(null, FIXED_CLOCK));
        assertThrows(IllegalArgumentException.class, () -> new LoanService(repository, null));
        assertNotNull(new LoanService(repository));
    }

    private static CreateLoanCommand sampleCommand() {
        return new CreateLoanCommand(
                "lender-1",
                "borrower-1",
                sampleAsset(),
                new Money(new BigDecimal("1000.00"), "USD"),
                FUTURE_DATE,
                "Education tuition",
                FAPI_ID
        );
    }

    private static QardHassanLoan.Asset sampleAsset() {
        return new QardHassanLoan.Asset("Fiat", "USD", new BigDecimal("1000.00"));
    }
}
