package com.masrufi.framework.infrastructure.persistence.waterfall;

import com.masrufi.framework.infrastructure.persistence.audit.ComplianceAuditEntityListener;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.data.domain.Persistable;

@Entity
@EntityListeners(ComplianceAuditEntityListener.class)
@Table(name = "msf_payment_waterfall_ledger")
public class PaymentWaterfallLedgerJpaEntity implements Persistable<String> {

    @Id
    @Column(name = "allocation_id", length = 64, nullable = false)
    private String allocationId;

    @Column(name = "loan_id", length = 255, nullable = false)
    private String loanId;

    @Column(name = "payer_id", length = 64, nullable = false)
    private String payerId;

    @Column(name = "account_mode", length = 32, nullable = false)
    private String accountMode;

    @Column(name = "payment_amount", precision = 19, scale = 2, nullable = false)
    private BigDecimal paymentAmount;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "assessed_late_fee", precision = 19, scale = 2, nullable = false)
    private BigDecimal assessedLateFee;

    @Column(name = "penalty_charge", precision = 19, scale = 2, nullable = false)
    private BigDecimal penaltyCharge;

    @Column(name = "charity_amount_routed", precision = 19, scale = 2, nullable = false)
    private BigDecimal charityAmountRouted;

    @Column(name = "grace_period_applied", nullable = false)
    private boolean gracePeriodApplied;

    @Column(name = "respa_transfer_safe_harbor_applied", nullable = false)
    private boolean respaTransferSafeHarborApplied;

    @Column(name = "fdcpa_dispute_freeze_applied", nullable = false)
    private boolean fdcpaDisputeFreezeApplied;

    @Column(name = "assessment_reason", length = 512, nullable = false)
    private String assessmentReason;

    @Column(name = "fees_applied", precision = 19, scale = 2, nullable = false)
    private BigDecimal feesApplied;

    @Column(name = "interest_applied", precision = 19, scale = 2, nullable = false)
    private BigDecimal interestApplied;

    @Column(name = "principal_applied", precision = 19, scale = 2, nullable = false)
    private BigDecimal principalApplied;

    @Column(name = "unapplied_excess", precision = 19, scale = 2, nullable = false)
    private BigDecimal unappliedExcess;

    @Column(name = "remaining_fees_due", precision = 19, scale = 2, nullable = false)
    private BigDecimal remainingFeesDue;

    @Column(name = "remaining_interest_due", precision = 19, scale = 2, nullable = false)
    private BigDecimal remainingInterestDue;

    @Column(name = "remaining_principal_due", precision = 19, scale = 2, nullable = false)
    private BigDecimal remainingPrincipalDue;

    @Column(name = "total_remaining_balance", precision = 19, scale = 2, nullable = false)
    private BigDecimal totalRemainingBalance;

    @Column(name = "partial_payment", nullable = false)
    private boolean partialPayment;

    @Column(name = "partial_payment_disposition", length = 48, nullable = false)
    private String partialPaymentDisposition;

    @Column(name = "charity_routed", nullable = false)
    private boolean charityRouted;

    @Column(name = "tila_compliant", nullable = false)
    private boolean tilaCompliant;

    @Column(name = "respa_compliant", nullable = false)
    private boolean respaCompliant;

    @Column(name = "fdcpa_compliant", nullable = false)
    private boolean fdcpaCompliant;

    @Column(name = "compliance_notes", length = 4000, nullable = false)
    private String complianceNotes;

    @Column(name = "payment_received_date", nullable = false)
    private LocalDate paymentReceivedDate;

    @Column(name = "credited_date", nullable = false)
    private LocalDate creditedDate;

    @Column(name = "payment_reference", length = 128)
    private String paymentReference;

    @Column(name = "idempotency_key", length = 128, nullable = false)
    private String idempotencyKey;

    @Column(name = "fapi_interaction_id", length = 128, nullable = false)
    private String fapiInteractionId;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    @Transient
    private boolean isNew;

    protected PaymentWaterfallLedgerJpaEntity() {}

    public PaymentWaterfallLedgerJpaEntity(
        String allocationId,
        String loanId,
        String payerId,
        String accountMode,
        BigDecimal paymentAmount,
        String currency,
        BigDecimal assessedLateFee,
        BigDecimal penaltyCharge,
        BigDecimal charityAmountRouted,
        boolean gracePeriodApplied,
        boolean respaTransferSafeHarborApplied,
        boolean fdcpaDisputeFreezeApplied,
        String assessmentReason,
        BigDecimal feesApplied,
        BigDecimal interestApplied,
        BigDecimal principalApplied,
        BigDecimal unappliedExcess,
        BigDecimal remainingFeesDue,
        BigDecimal remainingInterestDue,
        BigDecimal remainingPrincipalDue,
        BigDecimal totalRemainingBalance,
        boolean partialPayment,
        String partialPaymentDisposition,
        boolean charityRouted,
        boolean tilaCompliant,
        boolean respaCompliant,
        boolean fdcpaCompliant,
        String complianceNotes,
        LocalDate paymentReceivedDate,
        LocalDate creditedDate,
        String paymentReference,
        String idempotencyKey,
        String fapiInteractionId,
        Instant processedAt,
        boolean isNew
    ) {
        this.allocationId = allocationId;
        this.loanId = loanId;
        this.payerId = payerId;
        this.accountMode = accountMode;
        this.paymentAmount = paymentAmount;
        this.currency = currency;
        this.assessedLateFee = assessedLateFee;
        this.penaltyCharge = penaltyCharge;
        this.charityAmountRouted = charityAmountRouted;
        this.gracePeriodApplied = gracePeriodApplied;
        this.respaTransferSafeHarborApplied = respaTransferSafeHarborApplied;
        this.fdcpaDisputeFreezeApplied = fdcpaDisputeFreezeApplied;
        this.assessmentReason = assessmentReason;
        this.feesApplied = feesApplied;
        this.interestApplied = interestApplied;
        this.principalApplied = principalApplied;
        this.unappliedExcess = unappliedExcess;
        this.remainingFeesDue = remainingFeesDue;
        this.remainingInterestDue = remainingInterestDue;
        this.remainingPrincipalDue = remainingPrincipalDue;
        this.totalRemainingBalance = totalRemainingBalance;
        this.partialPayment = partialPayment;
        this.partialPaymentDisposition = partialPaymentDisposition;
        this.charityRouted = charityRouted;
        this.tilaCompliant = tilaCompliant;
        this.respaCompliant = respaCompliant;
        this.fdcpaCompliant = fdcpaCompliant;
        this.complianceNotes = complianceNotes;
        this.paymentReceivedDate = paymentReceivedDate;
        this.creditedDate = creditedDate;
        this.paymentReference = paymentReference;
        this.idempotencyKey = idempotencyKey;
        this.fapiInteractionId = fapiInteractionId;
        this.processedAt = processedAt;
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return allocationId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostPersist
    @PostLoad
    void markNotNew() {
        this.isNew = false;
    }

    public String getAllocationId() { return allocationId; }
    public String getLoanId() { return loanId; }
    public String getPayerId() { return payerId; }
    public String getAccountMode() { return accountMode; }
    public BigDecimal getPaymentAmount() { return paymentAmount; }
    public String getCurrency() { return currency; }
    public BigDecimal getAssessedLateFee() { return assessedLateFee; }
    public BigDecimal getPenaltyCharge() { return penaltyCharge; }
    public BigDecimal getCharityAmountRouted() { return charityAmountRouted; }
    public boolean isGracePeriodApplied() { return gracePeriodApplied; }
    public boolean isRespaTransferSafeHarborApplied() { return respaTransferSafeHarborApplied; }
    public boolean isFdcpaDisputeFreezeApplied() { return fdcpaDisputeFreezeApplied; }
    public String getAssessmentReason() { return assessmentReason; }
    public BigDecimal getFeesApplied() { return feesApplied; }
    public BigDecimal getInterestApplied() { return interestApplied; }
    public BigDecimal getPrincipalApplied() { return principalApplied; }
    public BigDecimal getUnappliedExcess() { return unappliedExcess; }
    public BigDecimal getRemainingFeesDue() { return remainingFeesDue; }
    public BigDecimal getRemainingInterestDue() { return remainingInterestDue; }
    public BigDecimal getRemainingPrincipalDue() { return remainingPrincipalDue; }
    public BigDecimal getTotalRemainingBalance() { return totalRemainingBalance; }
    public boolean isPartialPayment() { return partialPayment; }
    public String getPartialPaymentDisposition() { return partialPaymentDisposition; }
    public boolean isCharityRouted() { return charityRouted; }
    public boolean isTilaCompliant() { return tilaCompliant; }
    public boolean isRespaCompliant() { return respaCompliant; }
    public boolean isFdcpaCompliant() { return fdcpaCompliant; }
    public String getComplianceNotes() { return complianceNotes; }
    public LocalDate getPaymentReceivedDate() { return paymentReceivedDate; }
    public LocalDate getCreditedDate() { return creditedDate; }
    public String getPaymentReference() { return paymentReference; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getFapiInteractionId() { return fapiInteractionId; }
    public Instant getProcessedAt() { return processedAt; }
}
