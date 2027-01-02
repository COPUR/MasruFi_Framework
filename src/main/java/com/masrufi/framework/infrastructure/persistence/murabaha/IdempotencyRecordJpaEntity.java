package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.infrastructure.persistence.audit.ComplianceAuditEntityListener;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import org.springframework.data.domain.Persistable;

@Entity
@EntityListeners(ComplianceAuditEntityListener.class)
@Table(name = "msf_idempotency_records")
public class IdempotencyRecordJpaEntity implements Persistable<String> {

    @Id
    @Column(name = "record_id", length = 200, nullable = false)
    private String recordId;

    @Column(name = "scope", length = 64, nullable = false)
    private String scope;

    @Column(name = "idempotency_key", length = 128, nullable = false)
    private String idempotencyKey;

    @Column(name = "request_hash", length = 64, nullable = false)
    private String requestHash;

    @Column(name = "outcome_status", nullable = false)
    private int outcomeStatus;

    @Column(name = "payload_type", length = 64, nullable = false)
    private String payloadType;

    @Column(name = "payload_json", length = 16000, nullable = false)
    private String payloadJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Transient
    private boolean isNew;

    protected IdempotencyRecordJpaEntity() {}

    public IdempotencyRecordJpaEntity(
        String recordId,
        String scope,
        String idempotencyKey,
        String requestHash,
        int outcomeStatus,
        String payloadType,
        String payloadJson,
        Instant createdAt,
        Instant expiresAt,
        boolean isNew
    ) {
        this.recordId = recordId;
        this.scope = scope;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.outcomeStatus = outcomeStatus;
        this.payloadType = payloadType;
        this.payloadJson = payloadJson;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return recordId;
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

    public String getRecordId() {
        return recordId;
    }

    public String getScope() {
        return scope;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public int getOutcomeStatus() {
        return outcomeStatus;
    }

    public String getPayloadType() {
        return payloadType;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
