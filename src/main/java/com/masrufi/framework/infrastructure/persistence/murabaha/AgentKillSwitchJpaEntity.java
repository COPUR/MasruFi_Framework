package com.masrufi.framework.infrastructure.persistence.murabaha;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
@Table(name = "msf_agent_kill_switches")
public class AgentKillSwitchJpaEntity {

    @Id
    @Column(name = "agent_id", length = 64, nullable = false)
    private String agentId;

    @Column(name = "engaged", nullable = false)
    private boolean engaged;

    @Column(name = "reason", length = 512, nullable = false)
    private String reason;

    @Column(name = "updated_by", length = 64, nullable = false)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "engaged_at")
    private Instant engagedAt;

    @Column(name = "released_at")
    private Instant releasedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected AgentKillSwitchJpaEntity() {}

    public AgentKillSwitchJpaEntity(
        String agentId,
        boolean engaged,
        String reason,
        String updatedBy,
        Instant updatedAt,
        Instant engagedAt,
        Instant releasedAt
    ) {
        this.agentId = agentId;
        this.engaged = engaged;
        this.reason = reason;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
        this.engagedAt = engagedAt;
        this.releasedAt = releasedAt;
    }

    public void applyState(
        boolean engaged,
        String reason,
        String updatedBy,
        Instant updatedAt,
        Instant engagedAt,
        Instant releasedAt
    ) {
        this.engaged = engaged;
        this.reason = reason;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
        this.engagedAt = engagedAt;
        this.releasedAt = releasedAt;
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

    public String getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getEngagedAt() {
        return engagedAt;
    }

    public Instant getReleasedAt() {
        return releasedAt;
    }

    public long getVersion() {
        return version;
    }
}
