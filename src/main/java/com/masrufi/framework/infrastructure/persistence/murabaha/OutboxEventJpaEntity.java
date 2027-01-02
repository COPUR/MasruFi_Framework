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
@Table(name = "msf_outbox_events")
public class OutboxEventJpaEntity implements Persistable<String> {

    @Id
    @Column(name = "ce_id", length = 64, nullable = false)
    private String ceId;

    @Column(name = "ce_type", length = 128, nullable = false)
    private String ceType;

    @Column(name = "ce_spec_version", length = 16, nullable = false)
    private String ceSpecVersion;

    @Column(name = "ce_source", length = 255, nullable = false)
    private String ceSource;

    @Column(name = "ce_time", nullable = false)
    private Instant ceTime;

    @Column(name = "traceparent", length = 128, nullable = false)
    private String traceparent;

    @Column(name = "mandate_id", length = 64, nullable = false)
    private String mandateId;

    @Column(name = "topic", length = 128, nullable = false)
    private String topic;

    @Column(name = "partition_key", length = 128, nullable = false)
    private String partitionKey;

    @Column(name = "payload_json", length = 16000, nullable = false)
    private String payloadJson;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Transient
    private boolean isNew;

    protected OutboxEventJpaEntity() {}

    public OutboxEventJpaEntity(
        String ceId,
        String ceType,
        String ceSpecVersion,
        String ceSource,
        Instant ceTime,
        String traceparent,
        String mandateId,
        String topic,
        String partitionKey,
        String payloadJson,
        Instant confirmedAt,
        boolean isNew
    ) {
        this.ceId = ceId;
        this.ceType = ceType;
        this.ceSpecVersion = ceSpecVersion;
        this.ceSource = ceSource;
        this.ceTime = ceTime;
        this.traceparent = traceparent;
        this.mandateId = mandateId;
        this.topic = topic;
        this.partitionKey = partitionKey;
        this.payloadJson = payloadJson;
        this.confirmedAt = confirmedAt;
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return ceId;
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

    public String getCeId() {
        return ceId;
    }

    public String getCeType() {
        return ceType;
    }

    public String getCeSpecVersion() {
        return ceSpecVersion;
    }

    public String getCeSource() {
        return ceSource;
    }

    public Instant getCeTime() {
        return ceTime;
    }

    public String getTraceparent() {
        return traceparent;
    }

    public String getMandateId() {
        return mandateId;
    }

    public String getTopic() {
        return topic;
    }

    public String getPartitionKey() {
        return partitionKey;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }
}
