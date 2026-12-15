package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "msf_murabaha_markup_amendments")
public class MurabahaMarkupAmendmentJpaEntity implements Persistable<String> {

    @Id
    @Column(name = "amendment_id", length = 64, nullable = false)
    private String amendmentId;

    @Column(name = "case_id", length = 64, nullable = false)
    private String caseId;

    @Column(name = "mandate_id", length = 64, nullable = false)
    private String mandateId;

    @Column(name = "actor_id", length = 64, nullable = false)
    private String actorId;

    @Column(name = "previous_markup_minor", nullable = false)
    private long previousMarkupMinor;

    @Column(name = "new_markup_minor", nullable = false)
    private long newMarkupMinor;

    @Column(name = "previous_total_sale_minor", nullable = false)
    private long previousTotalSaleMinor;

    @Column(name = "new_total_sale_minor", nullable = false)
    private long newTotalSaleMinor;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "case_status_at_amendment", length = 48, nullable = false)
    private MurabahaCaseStatus caseStatusAtAmendment;

    @Column(name = "reason", length = 500, nullable = false)
    private String reason;

    @Column(name = "idempotency_key", length = 128, nullable = false)
    private String idempotencyKey;

    @Column(name = "amended_at", nullable = false)
    private Instant amendedAt;

    @Transient
    private boolean isNew;

    protected MurabahaMarkupAmendmentJpaEntity() {}

    public MurabahaMarkupAmendmentJpaEntity(
        String amendmentId,
        String caseId,
        String mandateId,
        String actorId,
        long previousMarkupMinor,
        long newMarkupMinor,
        long previousTotalSaleMinor,
        long newTotalSaleMinor,
        String currency,
        MurabahaCaseStatus caseStatusAtAmendment,
        String reason,
        String idempotencyKey,
        Instant amendedAt,
        boolean isNew
    ) {
        this.amendmentId = amendmentId;
        this.caseId = caseId;
        this.mandateId = mandateId;
        this.actorId = actorId;
        this.previousMarkupMinor = previousMarkupMinor;
        this.newMarkupMinor = newMarkupMinor;
        this.previousTotalSaleMinor = previousTotalSaleMinor;
        this.newTotalSaleMinor = newTotalSaleMinor;
        this.currency = currency;
        this.caseStatusAtAmendment = caseStatusAtAmendment;
        this.reason = reason;
        this.idempotencyKey = idempotencyKey;
        this.amendedAt = amendedAt;
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return amendmentId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    public String getAmendmentId() {
        return amendmentId;
    }

    public String getCaseId() {
        return caseId;
    }

    public String getMandateId() {
        return mandateId;
    }

    public String getActorId() {
        return actorId;
    }

    public long getPreviousMarkupMinor() {
        return previousMarkupMinor;
    }

    public long getNewMarkupMinor() {
        return newMarkupMinor;
    }

    public long getPreviousTotalSaleMinor() {
        return previousTotalSaleMinor;
    }

    public long getNewTotalSaleMinor() {
        return newTotalSaleMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public MurabahaCaseStatus getCaseStatusAtAmendment() {
        return caseStatusAtAmendment;
    }

    public String getReason() {
        return reason;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Instant getAmendedAt() {
        return amendedAt;
    }
}
