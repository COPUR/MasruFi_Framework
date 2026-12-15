package com.masrufi.framework.domain.murabaha.journey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MurabahaJourneyDomainTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-05T06:00:00Z"), ZoneOffset.UTC);

    @Test
    void mandateEnforcesScopesCapsAllowListExpiryAndRevocation() {
        AgentMandate mandate = new AgentMandate(
            "mnd-001",
            "agent-msf-1",
            "cust-101",
            Set.of("msf:murabaha:request", "msf:murabaha:screen"),
            100_000L,
            150_000L,
            "AED",
            Set.of("EQUIPMENT", "VEHICLE"),
            Instant.parse("2026-12-10T00:00:00Z")
        );

        mandate.authorize("msf:murabaha:request", "cust-101", "EQUIPMENT", 80_000L, "AED", Instant.now(FIXED_CLOCK));
        mandate.recordUsage(80_000L);

        assertThrows(MandateViolationException.class, () ->
            mandate.authorize("msf:murabaha:contract", "cust-101", "EQUIPMENT", 10_000L, "AED", Instant.now(FIXED_CLOCK)));
        assertThrows(MandateViolationException.class, () ->
            mandate.authorize("msf:murabaha:request", "cust-999", "EQUIPMENT", 10_000L, "AED", Instant.now(FIXED_CLOCK)));
        assertThrows(MandateViolationException.class, () ->
            mandate.authorize("msf:murabaha:request", "cust-101", "COMMODITY", 10_000L, "AED", Instant.now(FIXED_CLOCK)));
        assertThrows(MandateViolationException.class, () ->
            mandate.authorize("msf:murabaha:request", "cust-101", "EQUIPMENT", 105_000L, "AED", Instant.now(FIXED_CLOCK)));
        assertThrows(MandateViolationException.class, () ->
            mandate.authorize("msf:murabaha:request", "cust-101", "EQUIPMENT", 80_000L, "AED", Instant.now(FIXED_CLOCK)));
        assertThrows(MandateViolationException.class, () ->
            mandate.authorize("msf:murabaha:request", "cust-101", "EQUIPMENT", 10_000L, "USD", Instant.now(FIXED_CLOCK)));
        assertThrows(MandateViolationException.class, () ->
            mandate.authorize("msf:murabaha:request", "cust-101", "EQUIPMENT", 10_000L, "AED",
                Instant.parse("2026-12-10T00:00:01Z")));

        mandate.revoke();
        assertTrue(mandate.isRevoked());
        assertThrows(MandateViolationException.class, () ->
            mandate.authorize("msf:murabaha:request", "cust-101", "EQUIPMENT", 10_000L, "AED", Instant.now(FIXED_CLOCK)));
    }

    @Test
    void shariaScreeningFailsClosedForMissingOrUnapprovedRuleVersionAndProhibitedAssets() {
        ShariaBoardRuleSet approved = new ShariaBoardRuleSet(
            "SB-MUR-2026.1",
            "MURABAHA",
            ShariaBoardRuleSet.BoardApprovalStatus.APPROVED,
            "MSF-Board",
            Instant.parse("2026-01-01T00:00:00Z"),
            2500,
            Set.of("EQUIPMENT", "VEHICLE"),
            Set.of("CRYPTO_MARGIN", "GAMBLING"),
            true,
            true,
            true
        );
        ShariaBoardRuleSet draft = new ShariaBoardRuleSet(
            "SB-MUR-2025.0-DRAFT",
            "MURABAHA",
            ShariaBoardRuleSet.BoardApprovalStatus.DRAFT,
            "UNAPPROVED",
            Instant.parse("2025-01-01T00:00:00Z"),
            2000,
            Set.of("EQUIPMENT"),
            Set.of("GAMBLING"),
            true,
            true,
            true
        );
        ShariaBoardRuleCatalog catalog = version -> switch (version) {
            case "SB-MUR-2026.1" -> Optional.of(approved);
            case "SB-MUR-2025.0-DRAFT" -> Optional.of(draft);
            default -> Optional.empty();
        };

        MurabahaFinancingCase validCase = MurabahaFinancingCase.request(
            "case-1", "mnd-1", "cust-1", "EQUIPMENT", "Solar Inverter", "sup-1",
            10_000L, 1_000L, "AED", 3, "SB-MUR-2026.1"
        );
        assertEquals(MurabahaCaseStatus.REQUESTED, validCase.getStatus());

        MurabahaFinancingCase missingRuleCase = MurabahaFinancingCase.request(
            "case-2", "mnd-1", "cust-1", "EQUIPMENT", "Solar Inverter", "sup-1",
            10_000L, 1_000L, "AED", 3, "SB-UNKNOWN"
        );
        assertThrows(ShariaComplianceException.class, () ->
            missingRuleCase.screen(catalog, true, true, Instant.now(FIXED_CLOCK)));

        MurabahaFinancingCase draftRuleCase = MurabahaFinancingCase.request(
            "case-3", "mnd-1", "cust-1", "EQUIPMENT", "Solar Inverter", "sup-1",
            10_000L, 1_000L, "AED", 3, "SB-MUR-2025.0-DRAFT"
        );
        assertThrows(ShariaComplianceException.class, () ->
            draftRuleCase.screen(catalog, true, true, Instant.now(FIXED_CLOCK)));

        MurabahaFinancingCase prohibitedCase = MurabahaFinancingCase.request(
            "case-4", "mnd-1", "cust-1", "EQUIPMENT", "CRYPTO_MARGIN leverage rig", "sup-1",
            10_000L, 1_000L, "AED", 3, "SB-MUR-2026.1"
        );
        ShariaScreeningResult rejected = prohibitedCase.screen(catalog, true, true, Instant.now(FIXED_CLOCK));
        assertFalse(rejected.approved());
        assertEquals(MurabahaCaseStatus.SHARIA_REJECTED, prohibitedCase.getStatus());
    }

    @Test
    void murabahaLifecycleRequiresHitlSignatureAndComputesExactMinorUnitSchedule() {
        ShariaBoardRuleSet approved = new ShariaBoardRuleSet(
            "SB-MUR-2026.1",
            "MURABAHA",
            ShariaBoardRuleSet.BoardApprovalStatus.APPROVED,
            "MSF-Board",
            Instant.parse("2026-01-01T00:00:00Z"),
            2500,
            Set.of("EQUIPMENT"),
            Set.of("GAMBLING"),
            true,
            true,
            true
        );
        ShariaBoardRuleCatalog catalog = v -> Optional.of(approved);

        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            "case-10", "mnd-1", "cust-1", "EQUIPMENT", "Industrial Generator", "sup-1",
            9_000L, 1_000L, "AED", 3, "SB-MUR-2026.1"
        );
        ShariaScreeningResult screenResult = financingCase.screen(catalog, true, true, Instant.now(FIXED_CLOCK));
        assertTrue(screenResult.approved());
        assertEquals(MurabahaCaseStatus.SHARIA_APPROVED, financingCase.getStatus());

        financingCase.prepareContract("acq-100");
        assertEquals(MurabahaCaseStatus.PENDING_HUMAN_SIGNATURE, financingCase.getStatus());
        assertEquals(10_000L, financingCase.getTotalSaleMinor());

        // Fail-closed: cannot generate schedule before HITL signature
        assertThrows(MurabahaStateConflictException.class, () ->
            financingCase.generateSchedule(LocalDate.of(2027, 1, 1)));

        financingCase.recordHumanSignature("human-signer-1", "sig-ref-999", true, Instant.now(FIXED_CLOCK));
        assertEquals(MurabahaCaseStatus.CONTRACT_SIGNED, financingCase.getStatus());

        List<MurabahaInstallment> schedule = financingCase.generateSchedule(LocalDate.of(2027, 1, 1));
        assertEquals(3, schedule.size());
        long sum = schedule.stream().mapToLong(MurabahaInstallment::amountMinor).sum();
        assertEquals(10_000L, sum);
        assertEquals(3334L, schedule.get(0).amountMinor());
        assertEquals(3333L, schedule.get(1).amountMinor());
        assertEquals(3333L, schedule.get(2).amountMinor());
        assertEquals(LocalDate.of(2027, 1, 1), schedule.get(0).dueDate());
        assertEquals(LocalDate.of(2027, 3, 1), schedule.get(2).dueDate());
        assertEquals(MurabahaCaseStatus.SCHEDULE_ACTIVE, financingCase.getStatus());
    }

    @Test
    void mandateResetsDailyUsageAtUtcMidnightAndRuleSetHandlesLargeMarkupWithoutOverflow() {
        AgentMandate mandate = new AgentMandate(
            "mnd-rollover",
            "agent-msf-1",
            "cust-101",
            Set.of("msf:murabaha:request"),
            100_000L,
            100_000L,
            "AED",
            Set.of("EQUIPMENT"),
            Instant.parse("2026-12-10T00:00:00Z")
        );

        Instant day1 = Instant.parse("2026-12-05T23:59:59Z");
        mandate.authorizeAndRecordUsage("msf:murabaha:request", "cust-101", "EQUIPMENT", 90_000L, "AED", day1);
        assertEquals(90_000L, mandate.getConsumedDailyMinor());

        assertThrows(MandateViolationException.class, () ->
            mandate.authorizeAndRecordUsage("msf:murabaha:request", "cust-101", "EQUIPMENT", 20_000L, "AED", day1));

        Instant day2 = Instant.parse("2026-12-06T00:00:00Z");
        mandate.authorizeAndRecordUsage("msf:murabaha:request", "cust-101", "EQUIPMENT", 80_000L, "AED", day2);
        assertEquals(80_000L, mandate.getConsumedDailyMinor());

        ShariaBoardRuleSet ruleSet = new ShariaBoardRuleSet(
            "SB-MUR-2026.1",
            "MURABAHA",
            ShariaBoardRuleSet.BoardApprovalStatus.APPROVED,
            "MSF-Board",
            Instant.parse("2026-01-01T00:00:00Z"),
            2500,
            Set.of("EQUIPMENT"),
            Set.of("GAMBLING"),
            true,
            true,
            true
        );
        // 1.5e15 * 10_000 overflows signed int64, must succeed cleanly using BigInteger (1500 bps <= 2500 bps)
        ShariaScreeningResult hugeOk = ruleSet.evaluate(
            "EQUIPMENT",
            "Grid Battery Bank",
            1_000_000_000_000_000L,
            150_000_000_000_000L,
            true,
            true,
            day2
        );
        assertTrue(hugeOk.approved());

        ShariaScreeningResult hugeTooHigh = ruleSet.evaluate(
            "EQUIPMENT",
            "Grid Battery Bank",
            1_000_000_000_000_000L,
            300_000_000_000_000L,
            true,
            true,
            day2
        );
        assertFalse(hugeTooHigh.approved());
    }

    @Test
    void mandateRevocationCancelsUnsignedCaseAndBlocksSignWhileLeavingSignedCaseIntact() {
        MurabahaFinancingCase unsignedCase = MurabahaFinancingCase.request(
            "case-cancel-1", "mnd-1", "cust-1", "VEHICLE", "car", "sup-1",
            10_000_000L, 800_000L, "AED", 24, "SB-MUR-2026.1"
        );
        assertTrue(unsignedCase.cancelOnMandateRevoked());
        assertEquals(MurabahaCaseStatus.CANCELLED, unsignedCase.getStatus());
        assertFalse(unsignedCase.cancelOnMandateRevoked());
        assertThrows(MurabahaStateConflictException.class, () ->
            unsignedCase.recordHumanSignature("human-signer-01", "sig-1", true, FIXED_CLOCK.instant()));

        MurabahaFinancingCase signedCase = MurabahaFinancingCase.request(
            "case-signed-1", "mnd-1", "cust-1", "VEHICLE", "car", "sup-1",
            10_000_000L, 800_000L, "AED", 24, "SB-MUR-2026.1"
        );
        ShariaBoardRuleSet approved = new ShariaBoardRuleSet(
            "SB-MUR-2026.1", "MURABAHA", ShariaBoardRuleSet.BoardApprovalStatus.APPROVED,
            "MSF-Board", Instant.parse("2026-01-01T00:00:00Z"), 2500,
            Set.of("VEHICLE"), Set.of("GAMBLING"), true, true, true
        );
        signedCase.screen(v -> Optional.of(approved), true, true, FIXED_CLOCK.instant());
        signedCase.prepareContract("acq-1");
        signedCase.recordHumanSignature("human-signer-01", "sig-2", true, FIXED_CLOCK.instant());
        assertFalse(signedCase.cancelOnMandateRevoked());
        assertEquals(MurabahaCaseStatus.CONTRACT_SIGNED, signedCase.getStatus());

        assertThrows(MurabahaStateConflictException.class, () ->
            unsignedCase.payInstallment(1, 0, FIXED_CLOCK.instant()));

        signedCase.generateSchedule(LocalDate.of(2027, 1, 1));
        assertEquals(10_800_000L, signedCase.getOutstandingBalanceMinor());
        MurabahaFinancingCase.PaidInstallmentOutcome paid1 = signedCase.payInstallment(1, 0, FIXED_CLOCK.instant());
        assertEquals(0L, paid1.charityDonationMinor());
        assertEquals(0L, paid1.interestAccruedMinor());
        assertEquals(0L, paid1.servicerIncomeMinor());
        MurabahaFinancingCase.PaidInstallmentOutcome late3 = signedCase.payInstallment(3, 10, FIXED_CLOCK.instant());
        assertEquals(5_000L, late3.charityDonationMinor());
        assertEquals(0L, late3.servicerIncomeMinor());
        assertEquals(0L, signedCase.getAccruedInterestMinor());
        assertEquals(9_900_000L, signedCase.getOutstandingBalanceMinor());
        long settled = signedCase.settleEarly(v -> Optional.of(approved), "SB-MUR-2026.1", FIXED_CLOCK.instant());
        assertEquals(9_900_000L, settled);
        assertEquals(0L, signedCase.getSettlementPenaltyMinor());
        assertEquals(0L, signedCase.getOutstandingBalanceMinor());
        assertEquals(MurabahaCaseStatus.SETTLED, signedCase.getStatus());
    }

    @Test
    void markupAmendmentAllowedPreSignatureAndImmutablePostSignatureOrTerminal() {
        ShariaBoardRuleSet approved = new ShariaBoardRuleSet(
            "SB-MUR-2026.1", "MURABAHA", ShariaBoardRuleSet.BoardApprovalStatus.APPROVED,
            "MSF-Board", Instant.parse("2026-01-01T00:00:00Z"), 2500,
            Set.of("VEHICLE"), Set.of("GAMBLING"), true, true, true
        );
        ShariaBoardRuleCatalog catalog = v -> Optional.of(approved);
        Instant now = FIXED_CLOCK.instant();

        // 1. Pre-signature: REQUESTED -> SHARIA_APPROVED -> PENDING_HUMAN_SIGNATURE
        MurabahaFinancingCase c = MurabahaFinancingCase.request(
            "case-price-1", "mnd-1", "cust-1", "VEHICLE", "car", "sup-1",
            10_000_000L, 800_000L, "AED", 24, "SB-MUR-2026.1"
        );
        MurabahaFinancingCase.MarkupAmendmentOutcome r1 = c.amendMarkup(850_000L, "AED", catalog, now);
        assertEquals(800_000L, r1.previousMarkupMinor());
        assertEquals(850_000L, c.getMarkupMinor());
        assertEquals(10_850_000L, c.getTotalSaleMinor());

        c.screen(catalog, true, true, now);
        MurabahaFinancingCase.MarkupAmendmentOutcome r2 = c.amendMarkup(900_000L, "AED", catalog, now);
        assertEquals(850_000L, r2.previousMarkupMinor());
        assertEquals(900_000L, c.getMarkupMinor());
        assertEquals(10_900_000L, c.getTotalSaleMinor());

        // Post-screening markup exceeding maxMarkupBps (2500 bps = 2_500_000) is rejected without mutating price
        assertThrows(ShariaComplianceException.class, () -> c.amendMarkup(3_000_000L, "AED", catalog, now));
        assertEquals(900_000L, c.getMarkupMinor());
        assertEquals(10_900_000L, c.getTotalSaleMinor());

        // Validation guards
        assertThrows(IllegalArgumentException.class, () -> c.amendMarkup(-1L, "AED", catalog, now));
        assertThrows(IllegalArgumentException.class, () -> c.amendMarkup(900_000L, "USD", catalog, now));

        c.prepareContract("acq-price-1");
        c.amendMarkup(750_000L, "AED", catalog, now);
        assertEquals(750_000L, c.getMarkupMinor());
        assertEquals(10_750_000L, c.getTotalSaleMinor());

        // 2. Post-signature: CONTRACT_SIGNED, SCHEDULE_ACTIVE, SETTLED all reject with price_locked_after_signature
        c.recordHumanSignature("human-signer-01", "sig-price-1", true, now);
        MurabahaStateConflictException signedEx = assertThrows(
            MurabahaStateConflictException.class,
            () -> c.amendMarkup(900_000L, "AED", catalog, now)
        );
        assertEquals("price_locked_after_signature", signedEx.getCode());
        assertEquals(750_000L, c.getMarkupMinor());
        assertEquals(10_750_000L, c.getTotalSaleMinor());

        c.generateSchedule(LocalDate.of(2027, 1, 1));
        MurabahaStateConflictException activeEx = assertThrows(
            MurabahaStateConflictException.class,
            () -> c.amendMarkup(900_000L, "AED", catalog, now)
        );
        assertEquals("price_locked_after_signature", activeEx.getCode());

        c.settleEarly(catalog, "SB-MUR-2026.1", now);
        MurabahaStateConflictException settledEx = assertThrows(
            MurabahaStateConflictException.class,
            () -> c.amendMarkup(900_000L, "AED", catalog, now)
        );
        assertEquals("price_locked_after_signature", settledEx.getCode());

        // 3. Terminal states: CANCELLED, HITL_REJECTED, SHARIA_REJECTED all reject with price_locked_after_signature
        MurabahaFinancingCase cancelled = MurabahaFinancingCase.request(
            "case-price-c", "mnd-1", "cust-1", "VEHICLE", "car", "sup-1",
            10_000_000L, 800_000L, "AED", 24, "SB-MUR-2026.1"
        );
        cancelled.cancelOnMandateRevoked();
        assertEquals(
            "price_locked_after_signature",
            assertThrows(MurabahaStateConflictException.class, () -> cancelled.amendMarkup(900_000L, "AED", catalog, now)).getCode()
        );

        MurabahaFinancingCase hitlRejected = MurabahaFinancingCase.request(
            "case-price-h", "mnd-1", "cust-1", "VEHICLE", "car", "sup-1",
            10_000_000L, 800_000L, "AED", 24, "SB-MUR-2026.1"
        );
        hitlRejected.screen(catalog, true, true, now);
        hitlRejected.prepareContract("acq-h");
        hitlRejected.recordHumanSignature("human-signer-01", "sig-h", false, now);
        assertEquals(
            "price_locked_after_signature",
            assertThrows(MurabahaStateConflictException.class, () -> hitlRejected.amendMarkup(900_000L, "AED", catalog, now)).getCode()
        );

        MurabahaFinancingCase shariaRejected = MurabahaFinancingCase.request(
            "case-price-s", "mnd-1", "cust-1", "VEHICLE", "GAMBLING car", "sup-1",
            10_000_000L, 800_000L, "AED", 24, "SB-MUR-2026.1"
        );
        shariaRejected.screen(catalog, true, true, now);
        assertEquals(
            "price_locked_after_signature",
            assertThrows(MurabahaStateConflictException.class, () -> shariaRejected.amendMarkup(900_000L, "AED", catalog, now)).getCode()
        );

        // 4. AgentMandate.authorizePriceAmendment cap checks
        AgentMandate mandate = new AgentMandate(
            "mnd-price", "agent-1", "cust-1",
            Set.of("msf:murabaha:request"),
            11_000_000L, 12_000_000L, "AED", Set.of("VEHICLE"),
            now.plusSeconds(3600)
        );
        mandate.authorizeAndRecordUsage("msf:murabaha:request", "cust-1", "VEHICLE", 10_800_000L, "AED", now);
        mandate.authorizePriceAmendment("msf:murabaha:request", "cust-1", "VEHICLE", 10_900_000L, 100_000L, "AED", now);
        assertEquals(10_900_000L, mandate.getConsumedDailyMinor());
        assertThrows(MandateCapExceededException.class, () ->
            mandate.authorizePriceAmendment("msf:murabaha:request", "cust-1", "VEHICLE", 11_100_000L, 200_000L, "AED", now));
        assertThrows(IllegalArgumentException.class, () ->
            mandate.authorizePriceAmendment("msf:murabaha:request", "cust-1", "VEHICLE", 10_800_000L, -1L, "AED", now));
    }
}
