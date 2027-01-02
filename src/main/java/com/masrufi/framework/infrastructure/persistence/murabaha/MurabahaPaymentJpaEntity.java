package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.infrastructure.persistence.audit.ComplianceAuditEntityListener;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@EntityListeners(ComplianceAuditEntityListener.class)
@Table(name = "msf_murabaha_payments")
public class MurabahaPaymentJpaEntity {

    @Id
    @Column(name = "payment_id", length = 64, nullable = false)
    private String paymentId;

    @Column(name = "case_id", length = 64, nullable = false)
    private String caseId;

    @Column(name = "installment_number", nullable = false)
    private int installmentNumber;

    @Column(name = "amount_due_minor", nullable = false)
    private long amountDueMinor;

    @Column(name = "amount_paid_minor", nullable = false)
    private long amountPaidMinor;

    @Column(name = "days_late", nullable = false)
    private int daysLate;

    @Column(name = "late_charge_minor", nullable = false)
    private long lateChargeMinor;

    @Column(name = "charity_donation_minor", nullable = false)
    private long charityDonationMinor;

    @Column(name = "servicer_income_minor", nullable = false)
    private long servicerIncomeMinor;

    @Column(name = "interest_accrued_minor", nullable = false)
    private long interestAccruedMinor;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "idempotency_key", length = 128, nullable = false)
    private String idempotencyKey;

    @Column(name = "paid_at", nullable = false)
    private Instant paidAt;

    protected MurabahaPaymentJpaEntity() {}

    public MurabahaPaymentJpaEntity(
        String paymentId,
        String caseId,
        int installmentNumber,
        long amountDueMinor,
        long amountPaidMinor,
        int daysLate,
        long lateChargeMinor,
        long charityDonationMinor,
        long servicerIncomeMinor,
        long interestAccruedMinor,
        String currency,
        String idempotencyKey,
        Instant paidAt
    ) {
        this.paymentId = paymentId;
        this.caseId = caseId;
        this.installmentNumber = installmentNumber;
        this.amountDueMinor = amountDueMinor;
        this.amountPaidMinor = amountPaidMinor;
        this.daysLate = daysLate;
        this.lateChargeMinor = lateChargeMinor;
        this.charityDonationMinor = charityDonationMinor;
        this.servicerIncomeMinor = servicerIncomeMinor;
        this.interestAccruedMinor = interestAccruedMinor;
        this.currency = currency;
        this.idempotencyKey = idempotencyKey;
        this.paidAt = paidAt;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public String getCaseId() {
        return caseId;
    }

    public int getInstallmentNumber() {
        return installmentNumber;
    }
}
