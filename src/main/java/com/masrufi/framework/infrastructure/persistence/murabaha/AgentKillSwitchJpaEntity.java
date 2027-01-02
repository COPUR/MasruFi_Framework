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
import jakarta.persistence.Version;
import java.time.Instant;
import org.springframework.data.domain.Persistable;

@Entity
@EntityListeners(ComplianceAuditEntityListener.class)
@Table(name = "msf_agent_kill_switches")
public class AgentKillSwitchJpaEntity implements Persistable<String> {

    @Id
    @Column(name = "agent_id", length = 64, nullable = false)
    private String agentId;

    @Column(name = "engaged", nullable = false)
    private boolean engaged;

    @Column(name = "reason", length = 500, nullable = false)
    private String reason;

    @Column(name = "engaged_by", length = 64, nullable = false)
    private String engagedBy;

    @Column(name = "engaged_at", nullable = false)
    private Instant engagedAt;

    @Column(name = "released_by", length = 64)
    private String releasedBy;

    @Column(name = "released_at")
    private Instant releasedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Transient
    private boolean isNew;

    protected AgentKillSwitchJpaEntity() {}

    public AgentKillSwitchJpaEntity(
        String agentId,
        boolean engaged,
        String reason,
        String engagedBy,
        Instant engagedAt,
        String releasedBy,
        Instant releasedAt,
        long version,
        boolean isNew
    ) {
        this.agentId = agentId;
        this.engaged = engaged;
        this.reason = reason;
        this.engagedBy = engagedBy;
        this.engagedAt = engagedAt;
        this.releasedBy = releasedBy;
        this.releasedAt = releasedAt;
        this.version = version;
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return agentId;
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

    public String getAgentId() {
        return agentId;
    }

    public boolean isEngaged() {
        return engaged;
    }

    public String getReason() {
        return reason;
    }

    public String getEngagedBy() {
        return engagedBy;
    }

    public Instant getEngagedAt() {
        return engagedAt;
    }

    public String getReleasedBy() {
        return releasedBy;
    }

    public Instant getReleasedAt() {
        return releasedAt;
    }

    public long getVersion() {
        return version;
    }
}
