package com.masrufi.framework.domain.murabaha.journey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentScheduleJpaEntity;
import jakarta.persistence.Version;
import java.lang.reflect.Field;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class MurabahaScheduleRegenerationTest {

    private static MurabahaFinancingCase signedActiveCase(long costMinor, long markupMinor, int count) {
        MurabahaFinancingCase c = MurabahaFinancingCase.request(
            "CASE-MSF39-1",
            "MND-MSF39-1",
            "CUST-1",
            "VEHICLE",
            "Sedan",
            "SUP-1",
            costMinor,
            markupMinor,
            "AED",
            count,
            "SHARIA-2026-V1"
        );
        c.markShariaApproved(List.of("Halal asset"));
        c.recordFinancierAssetOwnership(Instant.parse("2026-01-01T09:00:00Z"), "OWN-1");
        c.prepareContract("ACQ-1");
        c.recordHumanSignature("SIGNER-1", "SIG-1", true, Instant.parse("2026-01-01T10:00:00Z"));
        c.generateSchedule(LocalDate.of(2026, 2, 1));
        return c;
    }

    @Test
    void partialPaymentRegeneratesRemainingInstallmentsWithoutAlteringContractedProfit() {
        // Cost 10,000,000 minor (100,000.00 AED), markup 800,000 minor (8,000.00 AED), total 10,800,000 minor, 4 instalments of 2,700,000
        MurabahaFinancingCase financingCase = signedActiveCase(10_000_000L, 800_000L, 4);
        Instant paidAt = Instant.parse("2026-02-01T12:00:00Z");

        MurabahaFinancingCase.PartialPaymentScheduleOutcome outcome =
            financingCase.regenerateScheduleAfterPartialPayment(1, 1_200_000L, paidAt);

        assertThat(outcome.installmentNumber()).isEqualTo(1);
        assertThat(outcome.partialAmountPaidMinor()).isEqualTo(1_200_000L);
        assertThat(outcome.totalContractedProfitMinor()).isEqualTo(800_000L);
        assertThat(outcome.outstandingBalanceMinor()).isEqualTo(9_600_000L);
        assertThat(financingCase.getMarkupMinor()).isEqualTo(800_000L);
        assertThat(financingCase.getTotalSaleMinor()).isEqualTo(10_800_000L);

        List<MurabahaInstallment> schedule = financingCase.getInstallments();
        assertThat(schedule).hasSize(4);
        assertThat(schedule.get(0).status()).isEqualTo("PARTIALLY_PAID");
        assertThat(schedule.get(0).amountMinor()).isEqualTo(1_200_000L);
        assertThat(schedule.get(1).amountMinor()).isEqualTo(3_200_000L);
        assertThat(schedule.get(2).amountMinor()).isEqualTo(3_200_000L);
        assertThat(schedule.get(3).amountMinor()).isEqualTo(3_200_000L);
        assertThat(schedule.stream().mapToLong(MurabahaInstallment::amountMinor).sum())
            .isEqualTo(10_800_000L);
    }

    @Test
    void rejectsNonPositiveOrFullAmountForPartialPayment() {
        MurabahaFinancingCase financingCase = signedActiveCase(10_000_000L, 800_000L, 4);
        Instant paidAt = Instant.parse("2026-02-01T12:00:00Z");

        assertThatThrownBy(() -> financingCase.regenerateScheduleAfterPartialPayment(1, 0L, paidAt))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> financingCase.regenerateScheduleAfterPartialPayment(1, 2_700_000L, paidAt))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void optimisticLockingVersionAnnotationPresentOnCaseAndPaymentScheduleEntities() {
        boolean caseHasVersion = Arrays.stream(MurabahaFinancingCaseJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class));
        boolean scheduleHasVersion = Arrays.stream(PaymentScheduleJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class));

        assertThat(caseHasVersion)
            .as("MurabahaFinancingCaseJpaEntity must enforce optimistic locking via @Version")
            .isTrue();
        assertThat(scheduleHasVersion)
            .as("PaymentScheduleJpaEntity must enforce optimistic locking via @Version")
            .isTrue();
    }
}
