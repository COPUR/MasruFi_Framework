package com.masrufi.framework.application.waterfall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.masrufi.framework.application.service.PaymentValidationException;
import com.masrufi.framework.domain.common.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentAllocationWaterfallServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-05T18:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    private PaymentAllocationWaterfallService newService() {
        PaymentWaterfallProperties props = new PaymentWaterfallProperties();
        props.setGracePeriodDays(15);
        props.setLateFeeRate(new BigDecimal("0.05"));
        props.setMaxLateFee(new BigDecimal("50.00"));
        props.setRespaTransferProtectionDays(60);
        props.setMaxPenaltyApr(new BigDecimal("0.24"));
        return new PaymentAllocationWaterfallService(props, FIXED_CLOCK);
    }

    @Test
    void allocatesPaymentStrictlyInOrderFeesThenInterestThenPrincipal() {
        PaymentAllocationWaterfallService service = newService();
        LocalDate today = LocalDate.of(2026, 12, 5);

        WaterfallAllocationResult result = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-1",
            "borrower-1",
            new Money(new BigDecimal("350.00"), "USD"),
            new Money(new BigDecimal("40.00"), "USD"),
            new Money(new BigDecimal("60.00"), "USD"),
            new Money(new BigDecimal("1000.00"), "USD"),
            Money.ofZero("USD"),
            0,
            WaterfallAccountMode.CONVENTIONAL_BANKING,
            true,
            false,
            null,
            today,
            today,
            BigDecimal.ZERO,
            UUID.randomUUID().toString(),
            "idem-wf-1",
            "REF-WF-1"
        ));

        assertNotNull(result.allocationId());
        assertEquals(new Money(new BigDecimal("40.00"), "USD"), result.feesApplied());
        assertEquals(new Money(new BigDecimal("60.00"), "USD"), result.interestApplied());
        assertEquals(new Money(new BigDecimal("250.00"), "USD"), result.principalApplied());
        assertEquals(Money.ofZero("USD"), result.unappliedExcess());
        assertEquals(Money.ofZero("USD"), result.remainingFeesDue());
        assertEquals(Money.ofZero("USD"), result.remainingInterestDue());
        assertEquals(new Money(new BigDecimal("750.00"), "USD"), result.remainingPrincipalDue());
        assertEquals(new Money(new BigDecimal("750.00"), "USD"), result.totalRemainingBalance());
        assertTrue(result.partialPayment());
        assertEquals(PartialPaymentDisposition.PARTIAL_APPLIED_WATERFALL, result.partialPaymentDisposition());
        assertTrue(result.compliance().tilaCompliant());
        assertTrue(result.compliance().respaCompliant());
        assertTrue(result.compliance().fdcpaCompliant());
    }

    @Test
    void assessesLateFeeAndPenaltyOnlyPastGracePeriodAndCapsAtMaxLateFeeWithoutPyramiding() {
        PaymentAllocationWaterfallService service = newService();
        LocalDate today = LocalDate.of(2026, 12, 5);

        // 30 days past due on 2000.00 overdue installment -> 5% = 100.00, capped at 50.00;
        // existing 25.00 unpaid fees are NOT included in late fee base (no fee-pyramiding).
        // Penalty = 2000.00 * 0.12 * 30 / 365 = 19.73
        WaterfallAllocationResult result = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-2",
            "borrower-1",
            new Money(new BigDecimal("120.00"), "USD"),
            new Money(new BigDecimal("25.00"), "USD"),
            new Money(new BigDecimal("40.00"), "USD"),
            new Money(new BigDecimal("2000.00"), "USD"),
            new Money(new BigDecimal("2000.00"), "USD"),
            30,
            WaterfallAccountMode.CONVENTIONAL_BANKING,
            true,
            false,
            null,
            today,
            today,
            new BigDecimal("0.12"),
            UUID.randomUUID().toString(),
            "idem-wf-2",
            "REF-WF-2"
        ));

        assertEquals(new Money(new BigDecimal("50.00"), "USD"), result.lateFeeAssessment().assessedLateFee());
        assertEquals(new Money(new BigDecimal("19.73"), "USD"), result.lateFeeAssessment().penaltyCharge());
        // Total fees due = 25.00 + 50.00 + 19.73 = 94.73
        assertEquals(new Money(new BigDecimal("94.73"), "USD"), result.totalFeesDueBeforePayment());
        assertEquals(new Money(new BigDecimal("94.73"), "USD"), result.feesApplied());
        // Remaining payment = 120.00 - 94.73 = 25.27 applied to interest (40.00 due -> 14.73 remaining)
        assertEquals(new Money(new BigDecimal("25.27"), "USD"), result.interestApplied());
        assertEquals(Money.ofZero("USD"), result.principalApplied());
        assertEquals(Money.ofZero("USD"), result.remainingFeesDue());
        assertEquals(new Money(new BigDecimal("14.73"), "USD"), result.remainingInterestDue());
        assertEquals(new Money(new BigDecimal("2000.00"), "USD"), result.remainingPrincipalDue());
    }

    @Test
    void enforcesRespaGracePeriodAnd60DayTransferSafeHarborAndFdcpaDisputeHold() {
        PaymentAllocationWaterfallService service = newService();
        LocalDate today = LocalDate.of(2026, 12, 5);

        // 1) Within 15-day grace period -> zero late fee
        WaterfallAllocationResult graceResult = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-3", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            10,
            WaterfallAccountMode.CONVENTIONAL_BANKING,
            true, false, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-grace", null
        ));
        assertTrue(graceResult.lateFeeAssessment().gracePeriodApplied());
        assertEquals(Money.ofZero("USD"), graceResult.lateFeeAssessment().assessedLateFee());

        // 2) RESPA 60-day servicing transfer safe harbor -> zero late fee even at 30 days past due
        WaterfallAllocationResult respaResult = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-3", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            30,
            WaterfallAccountMode.CONVENTIONAL_BANKING,
            true, false, 45, today, today, new BigDecimal("0.10"),
            UUID.randomUUID().toString(), "idem-respa", null
        ));
        assertTrue(respaResult.lateFeeAssessment().respaTransferSafeHarborApplied());
        assertEquals(Money.ofZero("USD"), respaResult.lateFeeAssessment().assessedLateFee());
        assertEquals(Money.ofZero("USD"), respaResult.lateFeeAssessment().penaltyCharge());

        // 3) FDCPA validation dispute active -> freezes new late fees and penalties
        WaterfallAllocationResult fdcpaResult = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-3", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            30,
            WaterfallAccountMode.CONVENTIONAL_BANKING,
            true, true, null, today, today, new BigDecimal("0.10"),
            UUID.randomUUID().toString(), "idem-fdcpa", null
        ));
        assertTrue(fdcpaResult.lateFeeAssessment().fdcpaDisputeFreezeApplied());
        assertEquals(Money.ofZero("USD"), fdcpaResult.lateFeeAssessment().assessedLateFee());
        assertEquals(Money.ofZero("USD"), fdcpaResult.lateFeeAssessment().penaltyCharge());
    }

    @Test
    void enforcesShariaZeroRibaModeAndFailsClosedOnUnauthorizedFeesOrTilaCreditingDelay() {
        PaymentAllocationWaterfallService service = newService();
        LocalDate today = LocalDate.of(2026, 12, 5);

        // Sharia mode rejects non-zero interest
        assertThrows(PaymentValidationException.class, () -> service.allocatePayment(new PaymentWaterfallCommand(
            "loan-4", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("10.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            Money.ofZero("USD"),
            0,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            true, false, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-riba", null
        )));

        // FDCPA 1692f(1): unauthorized fee rejected fail-closed
        assertThrows(PaymentValidationException.class, () -> service.allocatePayment(new PaymentWaterfallCommand(
            "loan-4", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            new Money(new BigDecimal("15.00"), "USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            Money.ofZero("USD"),
            0,
            WaterfallAccountMode.CONVENTIONAL_BANKING,
            false, false, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-unauth-fee", null
        )));

        // TILA prompt crediting fails closed when creditedDate > paymentReceivedDate
        assertThrows(PaymentValidationException.class, () -> service.allocatePayment(new PaymentWaterfallCommand(
            "loan-4", "borrower-1",
            new Money(new BigDecimal("500.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            Money.ofZero("USD"),
            0,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            true, false, null, today, today.plusDays(2), BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-tila-delay", null
        )));

        // FDCPA 1692f(1) allows fee-free principal/interest payments during grace period, RESPA safe harbor, or dispute freeze
        WaterfallAllocationResult graceNoAuth = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-4", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            10,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            false, false, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-grace-no-auth", null
        ));
        assertTrue(graceNoAuth.lateFeeAssessment().gracePeriodApplied());
        assertTrue(graceNoAuth.compliance().fdcpaCompliant());
        assertEquals(new Money(new BigDecimal("100.00"), "USD"), graceNoAuth.principalApplied());

        WaterfallAllocationResult respaNoAuth = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-4", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            30,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            false, false, 30, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-respa-no-auth", null
        ));
        assertTrue(respaNoAuth.lateFeeAssessment().respaTransferSafeHarborApplied());
        assertTrue(respaNoAuth.compliance().fdcpaCompliant());

        WaterfallAllocationResult disputeNoAuth = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-4", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            30,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            false, true, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-dispute-no-auth", null
        ));
        assertTrue(disputeNoAuth.lateFeeAssessment().fdcpaDisputeFreezeApplied());
        assertTrue(disputeNoAuth.compliance().fdcpaCompliant());

        // FDCPA 1692f(1) still rejects when a non-zero late fee would actually be assessed without agreement authorization
        assertThrows(PaymentValidationException.class, () -> service.allocatePayment(new PaymentWaterfallCommand(
            "loan-4", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            20,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            false, false, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-late-no-auth", null
        )));
    }

    @Test
    void handlesOverpaymentExcessAndShariaCharityRoutedLateFeeAndValidationGuards() {
        PaymentAllocationWaterfallService service = newService();
        LocalDate today = LocalDate.of(2026, 12, 5);

        // Overpayment in conventional mode produces OVERPAYMENT_WITH_EXCESS
        WaterfallAllocationResult overpaid = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-5", "borrower-1",
            new Money(new BigDecimal("200.00"), "USD"),
            new Money(new BigDecimal("10.00"), "USD"),
            new Money(new BigDecimal("20.00"), "USD"),
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            0,
            WaterfallAccountMode.CONVENTIONAL_BANKING,
            true, false, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-overpaid", null
        ));
        assertFalse(overpaid.partialPayment());
        assertEquals(PartialPaymentDisposition.OVERPAYMENT_WITH_EXCESS, overpaid.partialPaymentDisposition());
        assertEquals(new Money(new BigDecimal("70.00"), "USD"), overpaid.unappliedExcess());

        // Sharia zero-riba mode past grace period routes late commitment fee to charity separately from servicer fees
        WaterfallAllocationResult shariaLate = service.allocatePayment(new PaymentWaterfallCommand(
            "loan-6", "borrower-1",
            new Money(new BigDecimal("200.00"), "USD"),
            new Money(new BigDecimal("10.00"), "USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            20,
            WaterfallAccountMode.SHARIA_ZERO_RIBA,
            true, false, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-sharia-late", "REF-SHARIA-1"
        ));
        assertTrue(shariaLate.lateFeeAssessment().charityRouted());
        assertEquals(new Money(new BigDecimal("25.00"), "USD"), shariaLate.lateFeeAssessment().assessedLateFee());
        assertEquals(Money.ofZero("USD"), shariaLate.lateFeeAssessment().penaltyCharge());
        assertEquals(new Money(new BigDecimal("10.00"), "USD"), shariaLate.feesApplied());
        assertEquals(new Money(new BigDecimal("25.00"), "USD"), shariaLate.charityAmountRouted());
        assertEquals(new Money(new BigDecimal("165.00"), "USD"), shariaLate.principalApplied());
        assertEquals(today, shariaLate.paymentReceivedDate());
        assertEquals(today, shariaLate.creditedDate());
        assertEquals("REF-SHARIA-1", shariaLate.paymentReference());
        assertEquals(Money.ofZero("USD"), overpaid.charityAmountRouted());

        // Validation guards
        assertThrows(PaymentValidationException.class, () -> service.allocatePayment(null));
        assertThrows(PaymentValidationException.class, () -> service.allocatePayment(new PaymentWaterfallCommand(
            "loan-6", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("EUR"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            Money.ofZero("USD"),
            0,
            WaterfallAccountMode.CONVENTIONAL_BANKING,
            true, false, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-bad-ccy", null
        )));
        assertThrows(PaymentValidationException.class, () -> service.allocatePayment(new PaymentWaterfallCommand(
            "loan-6", "borrower-1",
            new Money(new BigDecimal("100.00"), "USD"),
            Money.ofZero("USD"),
            Money.ofZero("USD"),
            new Money(new BigDecimal("500.00"), "USD"),
            Money.ofZero("USD"),
            -1,
            WaterfallAccountMode.CONVENTIONAL_BANKING,
            true, false, null, today, today, BigDecimal.ZERO,
            UUID.randomUUID().toString(), "idem-neg-dpd", null
        )));
    }
}
