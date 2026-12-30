package com.masrufi.framework.infrastructure.persistence.murabaha;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/**
 * Persisted Murabaha repayment receipt with itemized principal/profit allocation and @Version optimistic locking.
 */
@Entity
@Table(name = "msf_murabaha_payment_receipts")
public class PaymentReceiptJpaEntity {

    @Id
    @Column(name = "receipt_id", length = 64, nullable = false)
    private String receiptId;

    @Column(name = "case_id", length = 64, nullable = false)
    private String caseId;

    @Column(name = "payment_id", length = 64, nullable = false)
    private String paymentId;

    @Column(name = "installment_number", nullable = false)
    private int installmentNumber;

    @Column(name = "total_paid_minor", nullable = false)
    private long totalPaidMinor;

    @Column(name = "principal_allocated_minor", nullable = false)
    private long principalAllocatedMinor;

    @Column(name = "profit_allocated_minor", nullable = false)
    private long profitAllocatedMinor;

    @Column(name = "charity_donation_minor", nullable = false)
    private long charityDonationMinor;

    @Column(name = "interest_accrued_minor", nullable = false)
    private long interestAccruedMinor;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "issued_at", nullable = false)
    private Instant issuedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected PaymentReceiptJpaEntity() {}

    public PaymentReceiptJpaEntity(
        String receiptId,
        String caseId,
        String paymentId,
        int installmentNumber,
        long totalPaidMinor,
        long principalAllocatedMinor,
        long profitAllocatedMinor,
        long charityDonationMinor,
        String currency,
        Instant issuedAt
    ) {
        this.receiptId = receiptId;
        this.caseId = caseId;
        this.paymentId = paymentId;
        this.installmentNumber = installmentNumber;
        this.totalPaidMinor = totalPaidMinor;
        this.principalAllocatedMinor = principalAllocatedMinor;
        this.profitAllocatedMinor = profitAllocatedMinor;
        this.charityDonationMinor = charityDonationMinor;
        this.interestAccruedMinor = 0L;
        this.currency = currency;
        this.issuedAt = issuedAt;
    }

    public void recordReissue(Instant reissuedAt) {
        if (reissuedAt == null) {
            throw new IllegalArgumentException("reissuedAt must not be null");
        }
        this.issuedAt = reissuedAt;
    }

    public String getReceiptId() {
        return receiptId;
    }

    public String getCaseId() {
        return caseId;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public int getInstallmentNumber() {
        return installmentNumber;
    }

    public long getTotalPaidMinor() {
        return totalPaidMinor;
    }

    public long getPrincipalAllocatedMinor() {
        return principalAllocatedMinor;
    }

    public long getProfitAllocatedMinor() {
        return profitAllocatedMinor;
    }

    public long getCharityDonationMinor() {
        return charityDonationMinor;
    }

    public long getInterestAccruedMinor() {
        return interestAccruedMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public long getVersion() {
        return version;
    }
}
