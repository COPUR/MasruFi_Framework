package com.masrufi.framework.infrastructure.persistence.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "msf_security_audit_logs")
public class SecurityAuditLogJpaEntity implements Persistable<String> {

    @Id
    @Column(name = "audit_id", length = 64, nullable = false)
    private String auditId;

    @Column(name = "event_type", length = 64, nullable = false)
    private String eventType;

    @Column(name = "entity_id", length = 128, nullable = false)
    private String entityId;

    @Column(name = "actor_id", length = 128, nullable = false)
    private String actorId;

    @Column(name = "fapi_interaction_id", length = 128)
    private String fapiInteractionId;

    @Column(name = "traceparent", length = 128, nullable = false)
    private String traceparent;

    @Column(name = "ip_fingerprint", length = 64)
    private String ipFingerprint;

    @Column(name = "ip_present", nullable = false)
    private boolean ipPresent;

    @Column(name = "user_agent", length = 256)
    private String userAgent;

    @Column(name = "outcome", length = 32, nullable = false)
    private String outcome;

    @Column(name = "detail_summary", length = 512, nullable = false)
    private String detailSummary;

    @Column(name = "metadata_json", length = 4000, nullable = false)
    private String metadataJson;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Transient
    private boolean isNew;

    protected SecurityAuditLogJpaEntity() {}

    public SecurityAuditLogJpaEntity(
        String auditId,
        String eventType,
        String entityId,
        String actorId,
        String fapiInteractionId,
        String traceparent,
        String ipFingerprint,
        boolean ipPresent,
        String userAgent,
        String outcome,
        String detailSummary,
        String metadataJson,
        Instant occurredAt,
        boolean isNew
    ) {
        this.auditId = auditId;
        this.eventType = eventType;
        this.entityId = entityId;
        this.actorId = actorId;
        this.fapiInteractionId = fapiInteractionId;
        this.traceparent = traceparent;
        this.ipFingerprint = ipFingerprint;
        this.ipPresent = ipPresent;
        this.userAgent = userAgent;
        this.outcome = outcome;
        this.detailSummary = detailSummary;
        this.metadataJson = metadataJson;
        this.occurredAt = occurredAt;
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return auditId;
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

    public String getAuditId() {
        return auditId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getEntityId() {
        return entityId;
    }

    public String getActorId() {
        return actorId;
    }

    public String getFapiInteractionId() {
        return fapiInteractionId;
    }

    public String getTraceparent() {
        return traceparent;
    }

    public String getIpFingerprint() {
        return ipFingerprint;
    }

    public boolean isIpPresent() {
        return ipPresent;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public String getOutcome() {
        return outcome;
    }

    public String getDetailSummary() {
        return detailSummary;
    }

    public String getMetadataJson() {
        return metadataJson;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }
}
