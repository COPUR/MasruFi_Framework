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

    @Test
    void shouldRejectInvalidAmountsAndExposeContractDetails() {
        SalamContract empty = new SalamContract();
        assertNotNull(empty.getId());
        SalamContract.Asset emptyAsset = new SalamContract.Asset();
        assertNull(emptyAsset.getSpecifications());

        SalamContract.Asset asset = new SalamContract.Asset("Cryptocurrency", "MasruFi Token", "MASRUF", "ERC-20 Utility Token");
        LocalDate deliveryDate = LocalDate.now().plusMonths(6);
        assertThrows(IllegalArgumentException.class, () ->
                new SalamContract("bank-xyz", "proj-789", asset, BigDecimal.ZERO, new Money(new BigDecimal("100000"), "USDC"), deliveryDate));
        assertThrows(IllegalArgumentException.class, () ->
                new SalamContract("bank-xyz", "proj-789", asset, new BigDecimal("10"), Money.ofZero("USDC"), deliveryDate));

        SalamContract contract = new SalamContract("bank-xyz", "proj-789", asset,
                new BigDecimal("2000000"), new Money(new BigDecimal("100000"), "USDC"), deliveryDate);
        assertEquals("bank-xyz", contract.getBuyerId());
        assertEquals("proj-789", contract.getSellerId());
        assertEquals("Cryptocurrency", contract.getAsset().getType());
        assertEquals("MasruFi Token", contract.getAsset().getName());
        assertEquals("ERC-20 Utility Token", contract.getAsset().getSpecifications());
    }
}