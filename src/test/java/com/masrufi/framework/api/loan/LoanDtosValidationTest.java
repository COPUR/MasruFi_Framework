package com.masrufi.framework.api.loan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.masrufi.framework.api.loan.LoanDtos.CreateLoanRequest;
import com.masrufi.framework.api.loan.LoanDtos.LoanAssetDto;
import com.masrufi.framework.api.loan.LoanDtos.LoanPaymentHistoryResponse;
import com.masrufi.framework.api.loan.LoanDtos.LoanPaymentReceiptResponse;
import com.masrufi.framework.api.loan.LoanDtos.LoanPortfolioResponse;
import com.masrufi.framework.api.loan.LoanDtos.LoanSummaryResponse;
import com.masrufi.framework.api.loan.LoanDtos.ProcessLoanPaymentRequest;
import com.masrufi.framework.api.loan.LoanDtos.ProcessWaterfallPaymentRequest;
import com.masrufi.framework.application.service.LoanSummary;
import com.masrufi.framework.application.service.PaymentAllocation;
import com.masrufi.framework.application.service.PaymentReceipt;
import com.masrufi.framework.application.waterfall.WaterfallAccountMode;
import com.masrufi.framework.domain.common.Money;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LoanDtosValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void enforcesStrictValidationOnCreateAndPaymentRequests() {
        LoanAssetDto validAsset = new LoanAssetDto("Currency", "USD", new BigDecimal("100.00"));
        CreateLoanRequest validCreate = new CreateLoanRequest(
            "lender-1",
            "borrower-1",
            validAsset,
            new BigDecimal("1500.00"),
            "USD",
            LocalDate.of(2027, 6, 1),
            "Working capital"
        );
        assertTrue(validator.validate(validCreate).isEmpty());

        CreateLoanRequest badCurrency = new CreateLoanRequest(
            "lender-1",
            "borrower-1",
            validAsset,
            new BigDecimal("1500.00"),
            "U1$",
            LocalDate.of(2027, 6, 1),
            "Working capital"
        );
        assertFalse(validator.validate(badCurrency).isEmpty(), "Non-alphabetic currency must fail @Pattern");

        CreateLoanRequest badScale = new CreateLoanRequest(
            "lender-1",
            "borrower-1",
            validAsset,
            new BigDecimal("1500.123"),
            "USD",
            LocalDate.of(2027, 6, 1),
            "Working capital"
        );
        assertFalse(validator.validate(badScale).isEmpty(), ">2 decimal places must fail @Digits");

        CreateLoanRequest badActorId = new CreateLoanRequest(
            "lender 1;DROP TABLE",
            "borrower-1",
            validAsset,
            new BigDecimal("1500.00"),
            "USD",
            LocalDate.of(2027, 6, 1),
            "Working capital"
        );
        Set<ConstraintViolation<CreateLoanRequest>> actorViolations = validator.validate(badActorId);
        assertFalse(actorViolations.isEmpty(), "Unsafe characters in lenderId must fail @Pattern");

        ProcessLoanPaymentRequest badPaymentRef = new ProcessLoanPaymentRequest(
            "borrower-1",
            new BigDecimal("500.00"),
            "USD",
            "REF\nLOG_INJECT"
        );
        assertFalse(validator.validate(badPaymentRef).isEmpty(), "Control chars in paymentReference must fail @Pattern");

        ProcessWaterfallPaymentRequest badWaterfall = new ProcessWaterfallPaymentRequest(
            "payer bad",
            new BigDecimal("250.00"),
            "U99",
            new BigDecimal("10.00"),
            BigDecimal.ZERO,
            new BigDecimal("1000.00"),
            new BigDecimal("500.00"),
            5,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            true,
            false,
            null,
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2027, 1, 1),
            BigDecimal.ZERO,
            "WF-1"
        );
        assertTrue(validator.validate(badWaterfall).size() >= 2);
    }

    @Test
    void buildsTypedPaymentHistoryAndLoanPortfolioResponses() {
        PaymentReceipt r1 = new PaymentReceipt(
            "pay-1",
            "loan-42",
            "borrower-42",
            new Money(new BigDecimal("250.00"), "USD"),
            new PaymentAllocation(
                new Money(new BigDecimal("250.00"), "USD"),
                Money.ofZero("USD"),
                new Money(new BigDecimal("750.00"), "USD")
            ),
            "idem-1",
            "11111111-1111-1111-1111-111111111111",
            "REF-1",
            PaymentReceipt.PaymentStatus.COMPLETED,
            Instant.parse("2026-12-11T08:00:00Z")
        );
        PaymentReceipt r2 = new PaymentReceipt(
            "pay-2",
            "loan-42",
            "borrower-42",
            new Money(new BigDecimal("150.00"), "USD"),
            new PaymentAllocation(
                new Money(new BigDecimal("150.00"), "USD"),
                Money.ofZero("USD"),
                new Money(new BigDecimal("600.00"), "USD")
            ),
            "idem-2",
            "22222222-2222-2222-2222-222222222222",
            "REF-2",
            PaymentReceipt.PaymentStatus.COMPLETED,
            Instant.parse("2026-12-11T09:00:00Z")
        );

        LoanPaymentHistoryResponse history = LoanPaymentHistoryResponse.from(
            "loan-42",
            "USD",
            List.of(LoanPaymentReceiptResponse.from(r1), LoanPaymentReceiptResponse.from(r2))
        );
        assertEquals("loan-42", history.loanId());
        assertEquals(2, history.totalPayments());
        assertEquals(0, history.totalAmountPaid().amount().compareTo(new BigDecimal("400.00")));
        assertEquals("USD", history.totalAmountPaid().currency());

        LoanSummary s1 = new LoanSummary(
            "loan-42",
            "lender-1",
            "borrower-42",
            new Money(new BigDecimal("1000.00"), "USD"),
            new Money(new BigDecimal("400.00"), "USD"),
            new Money(new BigDecimal("600.00"), "USD"),
            LocalDate.of(2027, 6, 1),
            "Working capital",
            LoanSummary.LoanStatus.ACTIVE
        );
        LoanPortfolioResponse portfolio = LoanPortfolioResponse.from(
            "borrower-42",
            List.of(LoanSummaryResponse.from(s1))
        );
        assertEquals("borrower-42", portfolio.borrowerId());
        assertEquals(1, portfolio.totalLoans());
        assertEquals(0, portfolio.totalPrincipal().amount().compareTo(new BigDecimal("1000.00")));
        assertEquals(0, portfolio.totalRemainingBalance().amount().compareTo(new BigDecimal("600.00")));
    }
}
