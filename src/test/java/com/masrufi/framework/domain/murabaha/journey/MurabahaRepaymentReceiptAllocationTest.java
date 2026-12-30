package com.masrufi.framework.domain.murabaha.journey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.PaymentReceiptJpaEntity;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class MurabahaRepaymentReceiptAllocationTest {

    private static MurabahaFinancingCase signedActiveCase(long costMinor, long markupMinor, int count) {
        MurabahaFinancingCase c = MurabahaFinancingCase.rehydrate(
            "CASE-MSF40-1",
            "MND-MSF40-1",
            "CUST-1",
            "VEHICLE",
            "Sedan",
            "SUP-1",
            costMinor,
            markupMinor,
            "AED",
            count,
            "SHARIA-2026-V1",
            MurabahaCaseStatus.CONTRACT_SIGNED,
            List.of("Halal asset"),
            "ACQ-1",
            "SIGNER-1",
            "SIG-1",
            Instant.parse("2026-01-01T10:00:00Z"),
            true,
            List.of(),
            0L
        );
        c.generateSchedule(LocalDate.of(2026, 2, 1));
        return c;
    }

    @Test
    void generatesReceiptWithItemizedPrincipalAndProfitAllocation() {
        // Cost 10,000,000 minor (100,000.00 AED), profit 800,000 minor (8,000.00 AED), 4 instalments of 2,700,000
        MurabahaFinancingCase financingCase = signedActiveCase(10_000_000L, 800_000L, 4);
        Instant paidAt = Instant.parse("2026-02-01T12:00:00Z");
        financingCase.payInstallment(1, 0, paidAt);

        MurabahaFinancingCase.RepaymentReceiptBreakdown receipt =
            financingCase.generateRepaymentReceipt(1, "pay-msf40-1", paidAt);

        assertThat(receipt.installmentNumber()).isEqualTo(1);
        assertThat(receipt.paymentId()).isEqualTo("pay-msf40-1");
        assertThat(receipt.totalPaidMinor()).isEqualTo(2_700_000L);
        assertThat(receipt.principalAllocatedMinor()).isEqualTo(2_500_000L);
        assertThat(receipt.profitAllocatedMinor()).isEqualTo(200_000L);
        assertThat(receipt.principalAllocatedMinor() + receipt.profitAllocatedMinor())
            .isEqualTo(receipt.totalPaidMinor());
        assertThat(receipt.charityDonationMinor()).isEqualTo(0L);
        assertThat(receipt.interestAccruedMinor()).isEqualTo(0L);
        assertThat(receipt.currency()).isEqualTo("AED");
    }

    @Test
    void rejectsReceiptGenerationForUnpaidOutOfRangeOrBlankPaymentId() {
        MurabahaFinancingCase financingCase = signedActiveCase(10_000_000L, 800_000L, 4);
        Instant now = Instant.parse("2026-02-01T12:00:00Z");

        assertThatThrownBy(() -> financingCase.generateRepaymentReceipt(1, "pay-unpaid", now))
            .isInstanceOf(MurabahaStateConflictException.class);
        assertThatThrownBy(() -> financingCase.generateRepaymentReceipt(0, "pay-oob", now))
            .isInstanceOf(MurabahaStateConflictException.class);
        assertThatThrownBy(() -> financingCase.generateRepaymentReceipt(5, "pay-oob", now))
            .isInstanceOf(MurabahaStateConflictException.class);
        assertThatThrownBy(() -> financingCase.generateRepaymentReceipt(1, "   ", now))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void handlesLargeInstitutionalAmountsWithoutOverflowAndPreservesCharitySegregation() {
        // 1,000,000,000.00 AED principal + 80,000,000.00 AED profit across 4 installments -> avoids long*long overflow
        MurabahaFinancingCase largeCase = signedActiveCase(100_000_000_000L, 8_000_000_000L, 4);
        Instant paidAt = Instant.parse("2026-02-15T12:00:00Z");
        largeCase.payInstallment(1, 10, paidAt);

        MurabahaFinancingCase.RepaymentReceiptBreakdown receipt =
            largeCase.generateRepaymentReceipt(1, "pay-large-1", paidAt);

        assertThat(receipt.totalPaidMinor()).isEqualTo(27_000_000_000L);
        assertThat(receipt.principalAllocatedMinor()).isEqualTo(25_000_000_000L);
        assertThat(receipt.profitAllocatedMinor()).isEqualTo(2_000_000_000L);
        assertThat(receipt.charityDonationMinor()).isGreaterThan(0L);
        assertThat(receipt.interestAccruedMinor()).isEqualTo(0L);
    }

    @Test
    void optimisticLockingVersionAnnotationPresentOnCaseAndPaymentReceiptEntities() {
        boolean caseHasVersion = Arrays.stream(MurabahaFinancingCaseJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class));
        boolean receiptHasVersion = Arrays.stream(PaymentReceiptJpaEntity.class.getDeclaredFields())
            .anyMatch(f -> f.isAnnotationPresent(Version.class));

        assertThat(caseHasVersion)
            .as("MurabahaFinancingCaseJpaEntity must enforce optimistic locking via @Version")
            .isTrue();
        assertThat(receiptHasVersion)
            .as("PaymentReceiptJpaEntity must enforce optimistic locking via @Version")
            .isTrue();
    }
}
