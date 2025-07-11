package com.masrufi.framework.domain.istisna;

import com.masrufi.framework.domain.common.Money;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class IstisnaContractTest {

    @Test
    void shouldAllowMilestoneBasedPayments() {
        IstisnaContract.Asset asset = new IstisnaContract.Asset("DeFi Platform", "Detailed specifications", LocalDate.now().plusYears(1));
        List<IstisnaContract.PaymentMilestone> milestones = Arrays.asList(
                new IstisnaContract.PaymentMilestone("Milestone 1", new Money(new BigDecimal("50000"), "USDC"), IstisnaContract.PaymentMilestone.Status.PAID),
                new IstisnaContract.PaymentMilestone("Milestone 2", new Money(new BigDecimal("150000"), "USDC"), IstisnaContract.PaymentMilestone.Status.PENDING),
                new IstisnaContract.PaymentMilestone("Milestone 3", new Money(new BigDecimal("100000"), "USDC"), IstisnaContract.PaymentMilestone.Status.PENDING)
        );
        IstisnaContract.Compensation compensation = new IstisnaContract.Compensation("Revenue Sharing", new BigDecimal("15"), 5);
        IstisnaContract contract = new IstisnaContract("bank-xyz", "tech-co-123", asset, new Money(new BigDecimal("300000"), "USDC"), milestones, compensation);
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // contract.setId("test-id-123");

        assertEquals(3, contract.getPaymentSchedule().size());
        assertEquals(new Money(new BigDecimal("300000"), "USDC"), contract.getPaymentSchedule().stream().map(IstisnaContract.PaymentMilestone::getAmount).reduce(Money.ofZero("USDC"), Money::add));
    }

    @Test
    void shouldThrowExceptionIfTotalPriceIsNotPositive() {
        IstisnaContract.Asset asset = new IstisnaContract.Asset("DeFi Platform", "Detailed specifications", LocalDate.now().plusYears(1));
        List<IstisnaContract.PaymentMilestone> milestones = Arrays.asList(
                new IstisnaContract.PaymentMilestone("Milestone 1", new Money(new BigDecimal("50000"), "USDC"), IstisnaContract.PaymentMilestone.Status.PAID)
        );
        IstisnaContract.Compensation compensation = new IstisnaContract.Compensation("Revenue Sharing", new BigDecimal("15"), 5);
        assertThrows(IllegalArgumentException.class, () -> {
            new IstisnaContract("bank-xyz", "tech-co-123", asset, new Money(BigDecimal.ZERO, "USDC"), milestones, compensation);
        });
    }

    @Test
    void shouldThrowExceptionIfAssetSpecificationsAreNotDetailed() {
        IstisnaContract.Asset asset = new IstisnaContract.Asset("DeFi Platform", "", LocalDate.now().plusYears(1)); // Empty specifications
        List<IstisnaContract.PaymentMilestone> milestones = Arrays.asList(
                new IstisnaContract.PaymentMilestone("Milestone 1", new Money(new BigDecimal("50000"), "USDC"), IstisnaContract.PaymentMilestone.Status.PAID)
        );
        IstisnaContract.Compensation compensation = new IstisnaContract.Compensation("Revenue Sharing", new BigDecimal("15"), 5);
        assertThrows(IllegalArgumentException.class, () -> {
            new IstisnaContract("bank-xyz", "tech-co-123", asset, new Money(new BigDecimal("300000"), "USDC"), milestones, compensation);
        });
    }

    @Test
    void shouldThrowExceptionIfPaymentScheduleIsEmpty() {
        IstisnaContract.Asset asset = new IstisnaContract.Asset("DeFi Platform", "Detailed specifications", LocalDate.now().plusYears(1));
        List<IstisnaContract.PaymentMilestone> milestones = Arrays.asList(); // Empty list
        IstisnaContract.Compensation compensation = new IstisnaContract.Compensation("Revenue Sharing", new BigDecimal("15"), 5);
        assertThrows(IllegalArgumentException.class, () -> {
            new IstisnaContract("bank-xyz", "tech-co-123", asset, new Money(new BigDecimal("300000"), "USDC"), milestones, compensation);
        });
    }

    @Test
    void shouldThrowExceptionIfPaymentMilestonesDoNotSumToTotalPrice() {
        IstisnaContract.Asset asset = new IstisnaContract.Asset("DeFi Platform", "Detailed specifications", LocalDate.now().plusYears(1));
        List<IstisnaContract.PaymentMilestone> milestones = Arrays.asList(
                new IstisnaContract.PaymentMilestone("Milestone 1", new Money(new BigDecimal("50000"), "USDC"), IstisnaContract.PaymentMilestone.Status.PAID),
                new IstisnaContract.PaymentMilestone("Milestone 2", new Money(new BigDecimal("100000"), "USDC"), IstisnaContract.PaymentMilestone.Status.PENDING) // Sum is 150000
        );
        IstisnaContract.Compensation compensation = new IstisnaContract.Compensation("Revenue Sharing", new BigDecimal("15"), 5);
        assertThrows(IllegalArgumentException.class, () -> {
            new IstisnaContract("bank-xyz", "tech-co-123", asset, new Money(new BigDecimal("300000"), "USDC"), milestones, compensation); // Total price is 300000
        });
    }
}