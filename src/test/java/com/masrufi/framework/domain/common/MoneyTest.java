
package com.masrufi.framework.domain.common;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class MoneyTest {

    @Test
    void shouldCreateMoneyObjectCorrectly() {
        Money money = new Money(new BigDecimal("100.50"), "USD");
        assertEquals(new BigDecimal("100.50"), money.getAmount());
        assertEquals("USD", money.getCurrency());
    }

    

    @Test
    void shouldThrowExceptionForEmptyCurrency() {
        assertThrows(IllegalArgumentException.class, () -> {
            new Money(new BigDecimal("100.00"), "");
        });
    }

    @Test
    void shouldAddMoneyCorrectly() {
        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        Money m2 = new Money(new BigDecimal("50.00"), "USD");
        Money result = m1.add(m2);
        assertEquals(new Money(new BigDecimal("150.00"), "USD"), result);
    }

    @Test
    void shouldThrowExceptionWhenAddingDifferentCurrencies() {
        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        Money m2 = new Money(new BigDecimal("50.00"), "EUR");
        assertThrows(IllegalArgumentException.class, () -> {
            m1.add(m2);
        });
    }

    @Test
    void shouldSubtractMoneyCorrectly() {
        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        Money m2 = new Money(new BigDecimal("50.00"), "USD");
        Money result = m1.subtract(m2);
        assertEquals(new Money(new BigDecimal("50.00"), "USD"), result);
    }

    @Test
    void shouldThrowExceptionWhenSubtractingDifferentCurrencies() {
        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        Money m2 = new Money(new BigDecimal("50.00"), "EUR");
        assertThrows(IllegalArgumentException.class, () -> {
            m1.subtract(m2);
        });
    }

    @Test
    void shouldMultiplyMoneyCorrectly() {
        Money m1 = new Money(new BigDecimal("10.00"), "USD");
        Money result = m1.multiply(new BigDecimal("2.5"));
        assertEquals(new Money(new BigDecimal("25.00"), "USD"), result);
    }

    @Test
    void shouldDivideMoneyCorrectly() {
        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        Money result = m1.divide(new BigDecimal("4"));
        assertEquals(new Money(new BigDecimal("25.00"), "USD"), result);
    }

    @Test
    void shouldThrowExceptionWhenDividingByZero() {
        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        assertThrows(IllegalArgumentException.class, () -> {
            m1.divide(BigDecimal.ZERO);
        });
    }

    @Test
    void shouldBeEqualForSameAmountAndCurrency() {
        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        Money m2 = new Money(new BigDecimal("100.00"), "USD");
        assertEquals(m1, m2);
    }

    @Test
    void shouldNotBeEqualForDifferentAmount() {
        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        Money m2 = new Money(new BigDecimal("101.00"), "USD");
        assertNotEquals(m1, m2);
    }

    @Test
    void shouldNotBeEqualForDifferentCurrency() {
        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        Money m2 = new Money(new BigDecimal("100.00"), "EUR");
        assertNotEquals(m1, m2);
    }

    @Test
    void shouldSupportHashCodeToStringIdentityEqualsAndNoArgConstructor() {
        Money empty = new Money();
        assertNull(empty.getAmount());
        assertNull(empty.getCurrency());

        Money m1 = new Money(new BigDecimal("100.00"), "USD");
        Money m2 = new Money(new BigDecimal("100.0"), "USD");
        assertEquals(m1, m1);
        assertEquals(m1, m2);
        assertEquals(m1.hashCode(), m2.hashCode());
        assertNotEquals(m1, null);
        assertNotEquals(m1, "100.00 USD");
        assertEquals("100.00 USD", m1.toString());
        assertThrows(NullPointerException.class, () -> new Money(null, "USD"));
        assertThrows(NullPointerException.class, () -> new Money(BigDecimal.ONE, null));
    }
}
