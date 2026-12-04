package com.masrufi.framework.domain.musharakah;

import com.masrufi.framework.domain.common.Money;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class MusharakahPartnershipTest {

    @Test
    void shouldCalculateTotalCapitalCorrectly() {
        Map<String, Money> partners = Map.of("cust-456", new Money(new BigDecimal("40000"), "USDC"), "bank-xyz", new Money(new BigDecimal("60000"), "USDC"));
        Map<String, BigDecimal> profitSharing = Map.of("cust-456", new BigDecimal("0.5"), "bank-xyz", new BigDecimal("0.5"));
        MusharakahPartnership partnership = new MusharakahPartnership(partners, profitSharing);
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // partnership.setId("test-id-123");
        assertEquals(new Money(new BigDecimal("100000"), "USDC"), partnership.getTotalCapital());
    }

    @Test
    void shouldDistributeProfitsCorrectly() {
        Map<String, Money> partners = Map.of("cust-456", new Money(new BigDecimal("40000"), "USDC"), "bank-xyz", new Money(new BigDecimal("60000"), "USDC"));
        Map<String, BigDecimal> profitSharing = Map.of("cust-456", new BigDecimal("0.5"), "bank-xyz", new BigDecimal("0.5"));
        MusharakahPartnership partnership = new MusharakahPartnership(partners, profitSharing);
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // partnership.setId("test-id-123");
        Map<String, Money> profitDistribution = partnership.distributeProfits(new Money(new BigDecimal("10000"), "USDC"));
        assertEquals(new Money(new BigDecimal("5000.00"), "USDC"), profitDistribution.get("cust-456"));
        assertEquals(new Money(new BigDecimal("5000.00"), "USDC"), profitDistribution.get("bank-xyz"));
    }

    @Test
    void shouldDistributeLossesCorrectly() {
        Map<String, Money> partners = Map.of("cust-456", new Money(new BigDecimal("40000"), "USDC"), "bank-xyz", new Money(new BigDecimal("60000"), "USDC"));
        Map<String, BigDecimal> profitSharing = Map.of("cust-456", new BigDecimal("0.5"), "bank-xyz", new BigDecimal("0.5"));
        MusharakahPartnership partnership = new MusharakahPartnership(partners, profitSharing);
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // partnership.setId("test-id-123");
        Map<String, Money> lossDistribution = partnership.distributeLosses(new Money(new BigDecimal("10000"), "USDC"));
        assertEquals(new Money(new BigDecimal("4000.00"), "USDC"), lossDistribution.get("cust-456"));
        assertEquals(new Money(new BigDecimal("6000.00"), "USDC"), lossDistribution.get("bank-xyz"));
    }

    @Test
    void shouldThrowExceptionForInvalidProfitSharingRatios() {
        Map<String, Money> partners = Map.of("cust-456", new Money(new BigDecimal("40000"), "USDC"), "bank-xyz", new Money(new BigDecimal("60000"), "USDC"));
        Map<String, BigDecimal> profitSharing = Map.of("cust-456", new BigDecimal("0.6"), "bank-xyz", new BigDecimal("0.5"));
        assertThrows(IllegalArgumentException.class, () -> {
            new MusharakahPartnership(partners, profitSharing);
        });
    }

    @Test
    void shouldRejectEmptyPartnersAndExposePartnershipDetails() {
        MusharakahPartnership empty = new MusharakahPartnership();
        assertNotNull(empty.getId());
        assertThrows(IllegalArgumentException.class, () -> new MusharakahPartnership(Map.of(), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new MusharakahPartnership(null, Map.of()));

        Map<String, Money> partners = Map.of("cust-456", new Money(new BigDecimal("40000"), "USDC"), "bank-xyz", new Money(new BigDecimal("60000"), "USDC"));
        Map<String, BigDecimal> profitSharing = Map.of("cust-456", new BigDecimal("0.5"), "bank-xyz", new BigDecimal("0.5"));
        MusharakahPartnership partnership = new MusharakahPartnership(partners, profitSharing);

        assertEquals(partners, partnership.getPartners());
        assertEquals(profitSharing, partnership.getProfitSharingRatio());
        assertEquals(new BigDecimal("0.4"), partnership.getLossSharingRatio().get("cust-456"));
        assertEquals(new BigDecimal("0.6"), partnership.getLossSharingRatio().get("bank-xyz"));
    }
}