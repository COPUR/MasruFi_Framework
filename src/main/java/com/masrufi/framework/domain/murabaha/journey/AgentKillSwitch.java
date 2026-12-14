package com.masrufi.framework.domain.murabaha.journey;

import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable domain aggregate representing the per-agent Murabaha emergency kill switch state.
 */
public record AgentKillSwitch(
    String agentId,
    boolean engaged,
    String reason,
    String updatedBy,
    Instant updatedAt,
    Instant engagedAt,
    Instant releasedAt,
    long version
) {

    public static final Pattern IDENTIFIER_PATTERN = Pattern.compile("^[a-zA-Z0-9._:-]{1,64}$");
    public static final int MAX_REASON_LENGTH = 512;

    public AgentKillSwitch {
        validateIdentifier(agentId, "agentId");
        validateReason(reason);
        validateIdentifier(updatedBy, "updatedBy");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (version < 0L) {
            throw new IllegalArgumentException("version must not be negative");
        }
    }

    public static AgentKillSwitch disengaged(String agentId, Instant now) {
        return new AgentKillSwitch(agentId, false, "NOT_ENGAGED", "system", now, null, null, 0L);
    }

    public static AgentKillSwitch engageNew(String agentId, String reason, String actorId, Instant now) {
        return new AgentKillSwitch(agentId, true, reason.trim(), actorId, now, now, null, 0L);
    }

    public static AgentKillSwitch releaseNew(String agentId, String reason, String actorId, Instant now) {
        return new AgentKillSwitch(agentId, false, reason.trim(), actorId, now, null, now, 0L);
    }

    public AgentKillSwitch withEngaged(String newReason, String actorId, Instant now) {
        return new AgentKillSwitch(
            agentId,
            true,
            newReason == null ? null : newReason.trim(),
            actorId,
            now,
            now,
            releasedAt,
            version
        );
    }

    public AgentKillSwitch withReleased(String newReason, String actorId, Instant now) {
        return new AgentKillSwitch(
            agentId,
            false,
            newReason == null ? null : newReason.trim(),
            actorId,
            now,
            engagedAt,
            now,
            version
        );
    }

    public static void validateIdentifier(String value, String fieldName) {
        if (value == null || !IDENTIFIER_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException(fieldName + " must match " + IDENTIFIER_PATTERN.pattern());
        }
    }

    public static void validateReason(String value) {
        if (value == null || value.isBlank() || value.trim().length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException("reason must be non-blank and at most " + MAX_REASON_LENGTH + " characters");
        }
    }
}
