package com.masrufi.framework.domain.murabaha;

import com.masrufi.framework.domain.common.Money;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class MurabahaContractTest {

    @Test
    void shouldCalculateSalePriceCorrectly() {
        MurabahaContract.Asset asset = new MurabahaContract.Asset("Cryptocurrency", "Bitcoin", "BTC", 1);
        Money costPrice = new Money(new BigDecimal("50000"), "USDC");
        Money markup = new Money(new BigDecimal("5000"), "USDC");
        MurabahaContract contract = new MurabahaContract("cust-123", asset, costPrice, markup, 12);
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // contract.setId("test-id-123");
        assertEquals(new Money(new BigDecimal("55000"), "USDC"), contract.getSalePrice());
    }

    @Test
    void shouldCalculateInstallmentAmountCorrectly() {
        MurabahaContract.Asset asset = new MurabahaContract.Asset("Cryptocurrency", "Bitcoin", "BTC", 1);
        Money costPrice = new Money(new BigDecimal("50000"), "USDC");
        Money markup = new Money(new BigDecimal("5000"), "USDC");
        MurabahaContract contract = new MurabahaContract("cust-123", asset, costPrice, markup, 12);
        // For testing purposes, we can set the ID after creation if needed, or rely on JPA to generate it.
        // contract.setId("test-id-123");
        assertEquals(new Money(new BigDecimal("4583.33"), "USDC"), contract.getInstallmentAmount());
    }

    @Test
    void shouldThrowExceptionForNegativeCostPrice() {
        MurabahaContract.Asset asset = new MurabahaContract.Asset("Cryptocurrency", "Bitcoin", "BTC", 1);
        Money markup = new Money(new BigDecimal("5000"), "USDC");
        assertThrows(IllegalArgumentException.class, () -> {
            new MurabahaContract("cust-123", asset, new Money(new BigDecimal("-50000"), "USDC"), markup, 12);
        });
    }

    @Test
    void shouldThrowExceptionForNegativeMarkup() {
        MurabahaContract.Asset asset = new MurabahaContract.Asset("Cryptocurrency", "Bitcoin", "BTC", 1);
        Money costPrice = new Money(new BigDecimal("50000"), "USDC");
        assertThrows(IllegalArgumentException.class, () -> {
            new MurabahaContract("cust-123", asset, costPrice, new Money(new BigDecimal("-5000"), "USDC"), 12);
        });
    }

    @Test
    void shouldThrowExceptionIfCurrenciesMismatch() {
        MurabahaContract.Asset asset = new MurabahaContract.Asset("Cryptocurrency", "Bitcoin", "BTC", 1);
        Money costPrice = new Money(new BigDecimal("50000"), "USDC");
        Money markup = new Money(new BigDecimal("5000"), "EUR");
        assertThrows(IllegalArgumentException.class, () -> {
            new MurabahaContract("cust-123", asset, costPrice, markup, 12);
        });
    }

    @Test
    void shouldExposeContractAndAssetDetails() {
        MurabahaContract empty = new MurabahaContract();
        assertNotNull(empty.getId());
        MurabahaContract.Asset emptyAsset = new MurabahaContract.Asset();
        assertNull(emptyAsset.getTicker());

        MurabahaContract.Asset asset = new MurabahaContract.Asset("Cryptocurrency", "Bitcoin", "BTC", 1);
        Money costPrice = new Money(new BigDecimal("50000"), "USDC");
        Money markup = new Money(new BigDecimal("5000"), "USDC");
        MurabahaContract contract = new MurabahaContract("cust-123", asset, costPrice, markup, 12);

        assertEquals("cust-123", contract.getCustomerId());
        assertEquals("Cryptocurrency", contract.getAsset().getType());
        assertEquals("Bitcoin", contract.getAsset().getName());
        assertEquals("BTC", contract.getAsset().getTicker());
        assertEquals(1, contract.getAsset().getQuantity());
        assertEquals(costPrice, contract.getCostPrice());
        assertEquals(markup, contract.getMarkup());
        assertEquals(12, contract.getNumberOfInstallments());
        assertEquals(MurabahaContract.Status.ACTIVE, contract.getStatus());
    }
}