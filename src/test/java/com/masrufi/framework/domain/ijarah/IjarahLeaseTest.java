package com.masrufi.framework.domain.ijarah;

import com.masrufi.framework.domain.common.Money;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class IjarahLeaseTest {

    @Test
    void shouldCalculateTotalLeaseCostCorrectly() {
        IjarahLease.Asset asset = new IjarahLease.Asset("Hardware", "Antminer S19 Pro", 5, new Money(new BigDecimal("12000"), "USDC"));
        IjarahLease lease = new IjarahLease("bank-xyz", "cust-789", asset, 24, new Money(new BigDecimal("600"), "USDC"), new Money(new BigDecimal("1500"), "USDC"));
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // lease.setId("test-id-123");
        assertEquals(new Money(new BigDecimal("14400"), "USDC"), lease.getTotalLeaseCost());
    }

    @Test
    void shouldThrowExceptionForNonPositiveLeaseTerm() {
        IjarahLease.Asset asset = new IjarahLease.Asset("Hardware", "Antminer S19 Pro", 5, new Money(new BigDecimal("12000"), "USDC"));
        assertThrows(IllegalArgumentException.class, () -> {
            new IjarahLease("bank-xyz", "cust-789", asset, 0, new Money(new BigDecimal("600"), "USDC"), new Money(new BigDecimal("1500"), "USDC"));
        });
    }

    @Test
    void shouldThrowExceptionForNonPositiveMonthlyRental() {
        IjarahLease.Asset asset = new IjarahLease.Asset("Hardware", "Antminer S19 Pro", 5, new Money(new BigDecimal("12000"), "USDC"));
        assertThrows(IllegalArgumentException.class, () -> {
            new IjarahLease("bank-xyz", "cust-789", asset, 24, new Money(BigDecimal.ZERO, "USDC"), new Money(new BigDecimal("1500"), "USDC"));
        });
    }

    @Test
    void shouldThrowExceptionIfCurrenciesMismatch() {
        IjarahLease.Asset asset = new IjarahLease.Asset("Hardware", "Antminer S19 Pro", 5, new Money(new BigDecimal("12000"), "USDC"));
        assertThrows(IllegalArgumentException.class, () -> {
            new IjarahLease("bank-xyz", "cust-789", asset, 24, new Money(new BigDecimal("600"), "USDC"), new Money(new BigDecimal("1500"), "EUR"));
        });
    }

    @Test
    void shouldExposeLeaseAndAssetDetails() {
        IjarahLease empty = new IjarahLease();
        assertNotNull(empty.getId());
        IjarahLease.Asset emptyAsset = new IjarahLease.Asset();
        assertNull(emptyAsset.getName());

        IjarahLease.Asset asset = new IjarahLease.Asset("Hardware", "Antminer S19 Pro", 5, new Money(new BigDecimal("12000"), "USDC"));
        IjarahLease lease = new IjarahLease("bank-xyz", "cust-789", asset, 24,
                new Money(new BigDecimal("600"), "USDC"), new Money(new BigDecimal("1500"), "USDC"));

        assertEquals("bank-xyz", lease.getLessorId());
        assertEquals("cust-789", lease.getLesseeId());
        assertEquals("Hardware", lease.getAsset().getType());
        assertEquals("Antminer S19 Pro", lease.getAsset().getName());
        assertEquals(5, lease.getAsset().getQuantity());
        assertEquals(new Money(new BigDecimal("12000"), "USDC"), lease.getAsset().getCost());
        assertEquals(24, lease.getLeaseTermInMonths());
        assertEquals(new Money(new BigDecimal("600"), "USDC"), lease.getMonthlyRental());
        assertEquals(new Money(new BigDecimal("1500"), "USDC"), lease.getPurchaseOptionPrice());
    }
}