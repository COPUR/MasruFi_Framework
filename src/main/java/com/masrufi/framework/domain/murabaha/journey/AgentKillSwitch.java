package com.masrufi.framework.domain.murabaha.journey;

import java.time.Instant;
import java.util.Objects;

/**
 * Per-agent Murabaha kill-switch guardrail state persisted for human/auditor control.
 */
public class AgentKillSwitch {

    private final String agentId;
    private boolean engaged;
    private String reason;
    private String engagedBy;
    private Instant engagedAt;
    private String releasedBy;
    private Instant releasedAt;
    private long version;

    private AgentKillSwitch(
        String agentId,
        boolean engaged,
        String reason,
        String engagedBy,
        Instant engagedAt,
        String releasedBy,
        Instant releasedAt,
        long version
    ) {
        this.agentId = requireNonBlank(agentId, "agentId");
        this.engaged = engaged;
        this.reason = requireNonBlank(reason, "reason");
        this.engagedBy = requireNonBlank(engagedBy, "engagedBy");
        this.engagedAt = Objects.requireNonNull(engagedAt, "engagedAt must not be null");
        this.releasedBy = releasedBy;
        this.releasedAt = releasedAt;
        this.version = version;
    }

    public static AgentKillSwitch engageNew(String agentId, String reason, String actorId, Instant now) {
        return new AgentKillSwitch(agentId, true, reason, actorId, now, null, null, 0L);
    }

    public static AgentKillSwitch disengagedSnapshot(String agentId) {
        return new AgentKillSwitch(agentId, false, "NONE", "system", Instant.EPOCH, null, null, 0L);
    }

    public static AgentKillSwitch unengagedRelease(String agentId, String reason, String actorId, Instant now) {
        return new AgentKillSwitch(
            agentId,
            false,
            reason,
            "system",
            Instant.EPOCH,
            requireNonBlank(actorId, "actorId"),
            Objects.requireNonNull(now, "now must not be null"),
            0L
        );
    }

    public static AgentKillSwitch rehydrate(
        String agentId,
        boolean engaged,
        String reason,
        String engagedBy,
        Instant engagedAt,
        String releasedBy,
        Instant releasedAt,
        long version
    ) {
        return new AgentKillSwitch(agentId, engaged, reason, engagedBy, engagedAt, releasedBy, releasedAt, version);
    }

    public void engage(String reason, String actorId, Instant now) {
        this.engaged = true;
        this.reason = requireNonBlank(reason, "reason");
        this.engagedBy = requireNonBlank(actorId, "actorId");
        this.engagedAt = Objects.requireNonNull(now, "now must not be null");
        this.releasedBy = null;
        this.releasedAt = null;
    }

    public void release(String reason, String actorId, Instant now) {
        this.engaged = false;
        this.reason = requireNonBlank(reason, "reason");
        this.releasedBy = requireNonBlank(actorId, "actorId");
        this.releasedAt = Objects.requireNonNull(now, "now must not be null");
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

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }
}
