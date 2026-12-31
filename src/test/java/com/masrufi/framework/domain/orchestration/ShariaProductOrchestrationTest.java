package com.masrufi.framework.domain.orchestration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.masrufi.framework.application.contracts.IslamicContractType;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ShariaProductOrchestrationTest {

    private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");

    @Test
    void enforcesExplicitBianControlRecordTransitionsAcrossIslamicProducts() {
        ShariaProductOrchestration orchestration = ShariaProductOrchestration.initiate(
            "orch-001",
            IslamicContractType.IJARAH,
            "AAOIFI FAS-8 / FAS-32",
            "cust-41",
            "mnd-41",
            "EQUIPMENT",
            "Industrial Solar Array Lease",
            250_000L,
            15_000L,
            "AED",
            "SB-MUR-2026.1",
            NOW
        );

        assertEquals(ShariaProductOrchestrationStatus.INITIATED, orchestration.getStatus());
        assertEquals(265_000L, orchestration.getTotalObligationMinor());

        orchestration.markScreenedCompliant(List.of("Passed SB-MUR-2026.1 screening"), NOW.plusSeconds(5));
        assertEquals(ShariaProductOrchestrationStatus.SCREENED_COMPLIANT, orchestration.getStatus());

        orchestration.book(NOW.plusSeconds(10));
        assertEquals(ShariaProductOrchestrationStatus.BOOKED, orchestration.getStatus());
        assertNotNull(orchestration.getBookedAt());

        orchestration.settle(NOW.plusSeconds(20));
        assertEquals(ShariaProductOrchestrationStatus.SETTLED, orchestration.getStatus());
        assertNotNull(orchestration.getSettledAt());

        orchestration.reverse("Customer cooling-off compensation", NOW.plusSeconds(30));
        assertEquals(ShariaProductOrchestrationStatus.REVERSED, orchestration.getStatus());
        assertEquals("Customer cooling-off compensation", orchestration.getReversalReason());
        assertNotNull(orchestration.getReversedAt());
    }

    @Test
    void qardHassanRejectsNonZeroProfitOrMarkupFailClosed() {
        ShariaComplianceException ex = assertThrows(
            ShariaComplianceException.class,
            () -> ShariaProductOrchestration.initiate(
                "orch-qard-invalid",
                IslamicContractType.QARD_HASSAN,
                "AAOIFI SS-19",
                "cust-41",
                "mnd-41",
                "EQUIPMENT",
                "Benevolent Community Loan",
                100_000L,
                5_000L,
                "AED",
                "SB-MUR-2026.1",
                NOW
            )
        );
        assertTrue(ex.getMessage().contains("QARD_HASSAN"));
        assertTrue(ex.getMessage().contains("zero"));
    }

    @Test
    void illegalStateTransitionsFailClosedWithoutMutatingState() {
        ShariaProductOrchestration orchestration = ShariaProductOrchestration.initiate(
            "orch-002",
            IslamicContractType.MURABAHA,
            "AAOIFI FAS-2 / FAS-28",
            "cust-41",
            "mnd-41",
            "COMMODITY",
            "Certified Grain Lot",
            100_000L,
            5_000L,
            "AED",
            "SB-MUR-2026.1",
            NOW
        );

        assertThrows(ShariaOrchestrationStateException.class, () -> orchestration.book(NOW.plusSeconds(1)));
        assertThrows(ShariaOrchestrationStateException.class, () -> orchestration.settle(NOW.plusSeconds(1)));
        assertThrows(ShariaOrchestrationStateException.class, () -> orchestration.reverse("too early", NOW.plusSeconds(1)));
        assertEquals(ShariaProductOrchestrationStatus.INITIATED, orchestration.getStatus());

        orchestration.markScreenedCompliant(List.of("Approved"), NOW.plusSeconds(2));
        assertThrows(ShariaOrchestrationStateException.class, () -> orchestration.settle(NOW.plusSeconds(3)));
        assertEquals(ShariaProductOrchestrationStatus.SCREENED_COMPLIANT, orchestration.getStatus());

        orchestration.book(NOW.plusSeconds(4));
        orchestration.reverse("Cancelled after booking", NOW.plusSeconds(5));
        assertThrows(ShariaOrchestrationStateException.class, () -> orchestration.settle(NOW.plusSeconds(6)));
        assertEquals(ShariaProductOrchestrationStatus.REVERSED, orchestration.getStatus());
    }

    @Test
    void invalidInputsFailClosed() {
        assertThrows(IllegalArgumentException.class, () -> ShariaProductOrchestration.initiate(
            " ", IslamicContractType.SALAM, "AAOIFI FAS-7 / SS-10", "cust-1", "mnd-1",
            "COMMODITY", "Wheat", 1000L, 100L, "AED", "SB-MUR-2026.1", NOW
        ));
        assertThrows(IllegalArgumentException.class, () -> ShariaProductOrchestration.initiate(
            "orch-bad-amt", IslamicContractType.SALAM, "AAOIFI FAS-7 / SS-10", "cust-1", "mnd-1",
            "COMMODITY", "Wheat", 0L, 100L, "AED", "SB-MUR-2026.1", NOW
        ));
        assertThrows(IllegalArgumentException.class, () -> ShariaProductOrchestration.initiate(
            "orch-bad-profit", IslamicContractType.ISTISNA, "AAOIFI FAS-10 / SS-11", "cust-1", "mnd-1",
            "EQUIPMENT", "Turbine", 1000L, -1L, "AED", "SB-MUR-2026.1", NOW
        ));
        assertThrows(IllegalArgumentException.class, () -> ShariaProductOrchestration.initiate(
            "orch-bad-ccy", IslamicContractType.MUSHARAKAH, "AAOIFI FAS-4 / SS-12", "cust-1", "mnd-1",
            "REAL_ESTATE", "Warehouse", 1000L, 100L, "US", "SB-MUR-2026.1", NOW
        ));
    }
}
