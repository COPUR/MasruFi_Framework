package com.masrufi.framework.domain.salam;

import com.masrufi.framework.domain.common.Money;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class SalamContractTest {

    @Test
    void shouldRequireFullUpfrontPayment() {
        SalamContract.Asset asset = new SalamContract.Asset("Cryptocurrency", "MasruFi Token", "MASRUF", "ERC-20 Utility Token");
        SalamContract contract = new SalamContract("bank-xyz", "proj-789", asset, new BigDecimal("2000000"), new Money(new BigDecimal("100000"), "USDC"), LocalDate.now().plusMonths(6));
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // contract.setId("test-id-123");
        assertNotNull(contract.getTotalPrice());
        assertTrue(contract.getTotalPrice().getAmount().compareTo(BigDecimal.ZERO) > 0);
    }

    @Test
    void shouldDefineAssetQuantityAndDeliveryDate() {
        SalamContract.Asset asset = new SalamContract.Asset("Cryptocurrency", "MasruFi Token", "MASRUF", "ERC-20 Utility Token");
        SalamContract contract = new SalamContract("bank-xyz", "proj-789", asset, new BigDecimal("2000000"), new Money(new BigDecimal("100000"), "USDC"), LocalDate.now().plusMonths(6));
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // contract.setId("test-id-123");
        assertEquals("MASRUF", contract.getAsset().getTicker());
        assertEquals(new BigDecimal("2000000"), contract.getQuantity());
        assertNotNull(contract.getDeliveryDate());
        assertTrue(contract.getDeliveryDate().isAfter(LocalDate.now()));
    }

    @Test
    void shouldThrowExceptionIfDeliveryDateIsInPast() {
        SalamContract.Asset asset = new SalamContract.Asset("Cryptocurrency", "MasruFi Token", "MASRUF", "ERC-20 Utility Token");
        assertThrows(IllegalArgumentException.class, () -> {
            new SalamContract("bank-xyz", "proj-789", asset, new BigDecimal("2000000"), new Money(new BigDecimal("100000"), "USDC"), LocalDate.now().minusDays(1));
        });
    }

    @Test
    void shouldThrowExceptionIfAssetSpecificationsAreNotClear() {
        SalamContract.Asset asset = new SalamContract.Asset("Cryptocurrency", "MasruFi Token", "MASRUF", ""); // Empty specifications
        assertThrows(IllegalArgumentException.class, () -> {
            new SalamContract("bank-xyz", "proj-789", asset, new BigDecimal("2000000"), new Money(new BigDecimal("100000"), "USDC"), LocalDate.now().plusMonths(6));
        });
    }
}