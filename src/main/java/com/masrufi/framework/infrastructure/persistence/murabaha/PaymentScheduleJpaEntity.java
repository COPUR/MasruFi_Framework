package com.masrufi.framework.infrastructure.persistence.murabaha;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/**
 * Persisted Murabaha payment schedule with optimistic locking (@Version) for concurrent regeneration safety.
 */
@Entity
@Table(name = "msf_murabaha_payment_schedules")
public class PaymentScheduleJpaEntity {

    @Id
    @Column(name = "schedule_id", length = 64, nullable = false)
    private String scheduleId;

    @Column(name = "case_id", length = 64, nullable = false, unique = true)
    private String caseId;

    @Column(name = "total_sale_minor", nullable = false)
    private long totalSaleMinor;

    @Column(name = "markup_minor", nullable = false)
    private long markupMinor;

    @Column(name = "outstanding_balance_minor", nullable = false)
    private long outstandingBalanceMinor;

    @Column(name = "installments_json", nullable = false, columnDefinition = "TEXT")
    private String installmentsJson;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected PaymentScheduleJpaEntity() {}

    public PaymentScheduleJpaEntity(
        String scheduleId,
        String caseId,
        long totalSaleMinor,
        long markupMinor,
        long outstandingBalanceMinor,
        String installmentsJson,
        Instant updatedAt
    ) {
        this.scheduleId = scheduleId;
        this.caseId = caseId;
        this.totalSaleMinor = totalSaleMinor;
        this.markupMinor = markupMinor;
        this.outstandingBalanceMinor = outstandingBalanceMinor;
        this.installmentsJson = installmentsJson;
        this.updatedAt = updatedAt;
    }

    public void updateSchedule(
        long totalSaleMinor,
        long markupMinor,
        long outstandingBalanceMinor,
        String installmentsJson,
        Instant updatedAt
    ) {
        this.totalSaleMinor = totalSaleMinor;
        this.markupMinor = markupMinor;
        this.outstandingBalanceMinor = outstandingBalanceMinor;
        this.installmentsJson = installmentsJson;
        this.updatedAt = updatedAt;
    }

    public String getScheduleId() {
        return scheduleId;
    }

    public String getCaseId() {
        return caseId;
    }

    public long getTotalSaleMinor() {
        return totalSaleMinor;
    }

    public long getMarkupMinor() {
        return markupMinor;
    }

    public long getOutstandingBalanceMinor() {
        return outstandingBalanceMinor;
    }

    public String getInstallmentsJson() {
        return installmentsJson;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }
}
