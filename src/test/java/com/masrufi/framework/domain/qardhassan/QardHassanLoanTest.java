package com.masrufi.framework.domain.qardhassan;

import com.masrufi.framework.domain.common.Money;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class QardHassanLoanTest {

    @Test
    void shouldBeCompletelyInterestFree() {
        QardHassanLoan.Asset asset = new QardHassanLoan.Asset("Cryptocurrency", "ETH", new BigDecimal("1.0"));
        QardHassanLoan loan = new QardHassanLoan("bank-xyz", "student-007", asset, new Money(new BigDecimal("1.0"), "ETH"), LocalDate.now().plusMonths(3), "Educational course fees");
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // loan.setId("test-id-123");
        assertEquals(new Money(new BigDecimal("1.0"), "ETH"), loan.getPrincipalAmount());
        assertEquals(new Money(new BigDecimal("1.0"), "ETH"), loan.getRemainingBalance());
    }

    @Test
    void shouldOnlyRequirePrincipalRepayment() {
        QardHassanLoan.Asset asset = new QardHassanLoan.Asset("Cryptocurrency", "ETH", new BigDecimal("1.0"));
        QardHassanLoan loan = new QardHassanLoan("bank-xyz", "student-007", asset, new Money(new BigDecimal("1.0"), "ETH"), LocalDate.now().plusMonths(3), "Educational course fees");
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // loan.setId("test-id-123");
        loan.repay(new Money(new BigDecimal("0.5"), "ETH"));
        assertEquals(new Money(new BigDecimal("0.5"), "ETH"), loan.getRemainingBalance());
    }

    @Test
    void shouldThrowExceptionIfPrincipalAmountIsNotPositive() {
        QardHassanLoan.Asset asset = new QardHassanLoan.Asset("Cryptocurrency", "ETH", new BigDecimal("1.0"));
        assertThrows(IllegalArgumentException.class, () -> {
            new QardHassanLoan("bank-xyz", "student-007", asset, new Money(BigDecimal.ZERO, "ETH"), LocalDate.now().plusMonths(3), "Educational course fees");
        });
    }

    @Test
    void shouldAllowVoluntaryExtraPayment() {
        QardHassanLoan.Asset asset = new QardHassanLoan.Asset("Cryptocurrency", "ETH", new BigDecimal("1.0"));
        QardHassanLoan loan = new QardHassanLoan("bank-xyz", "student-007", asset, new Money(new BigDecimal("1.0"), "ETH"), LocalDate.now().plusMonths(3), "Educational course fees");
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // loan.setId("test-id-123");
        loan.repay(new Money(new BigDecimal("1.2"), "ETH")); // Repaying more than principal
        assertEquals(new Money(new BigDecimal("-0.2"), "ETH"), loan.getRemainingBalance()); // Negative balance indicates overpayment/gift
    }

    @Test
    void shouldThrowExceptionIfRepaymentCurrencyMismatch() {
        QardHassanLoan.Asset asset = new QardHassanLoan.Asset("Cryptocurrency", "ETH", new BigDecimal("1.0"));
        QardHassanLoan loan = new QardHassanLoan("bank-xyz", "student-007", asset, new Money(new BigDecimal("1.0"), "ETH"), LocalDate.now().plusMonths(3), "Educational course fees");
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // loan.setId("test-id-123");
        assertThrows(IllegalArgumentException.class, () -> {
            loan.repay(new Money(new BigDecimal("0.5"), "BTC"));
        });
    }
}