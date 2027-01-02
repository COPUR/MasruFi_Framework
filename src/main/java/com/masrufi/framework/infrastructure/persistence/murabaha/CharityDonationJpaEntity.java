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
@Table(name = "msf_charity_donations")
public class CharityDonationJpaEntity {

    @Id
    @Column(name = "donation_id", length = 64, nullable = false)
    private String donationId;

    @Column(name = "payment_id", length = 64, nullable = false, unique = true)
    private String paymentId;

    @Column(name = "case_id", length = 64, nullable = false)
    private String caseId;

    @Column(name = "customer_id", length = 64, nullable = false)
    private String customerId;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "charity_pool_code", length = 64, nullable = false)
    private String charityPoolCode;

    @Column(name = "disposition_status", length = 32, nullable = false)
    private String dispositionStatus;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    protected CharityDonationJpaEntity() {}

    public CharityDonationJpaEntity(
        String donationId,
        String paymentId,
        String caseId,
        String customerId,
        long amountMinor,
        String currency,
        String charityPoolCode,
        String dispositionStatus,
        Instant recordedAt
    ) {
        this.donationId = donationId;
        this.paymentId = paymentId;
        this.caseId = caseId;
        this.customerId = customerId;
        this.amountMinor = amountMinor;
        this.currency = currency;
        this.charityPoolCode = charityPoolCode;
        this.dispositionStatus = dispositionStatus;
        this.recordedAt = recordedAt;
    }
}
