package com.masrufi.framework.application.murabaha;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import com.masrufi.framework.domain.murabaha.journey.KillSwitchFeatureDisabledException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service managing the feature-flagged per-agent Murabaha kill switch (MSF-26).
 * Derives acting party strictly from the authenticated principal and persists state via Flyway V6.
 */
@Service
public class AgentKillSwitchService {

    private final AgentKillSwitchRepositoryPort repository;
    private final KillSwitchProperties properties;
    private final Clock clock;
    private final IdempotencyStore idempotencyStore;
    private final AuditService auditService;

    @Autowired
    public AgentKillSwitchService(
        AgentKillSwitchRepositoryPort repository,
        KillSwitchProperties properties,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider,
        ObjectProvider<IdempotencyProperties> idempotencyPropertiesProvider,
        ObjectProvider<AuditService> auditServiceProvider
    ) {
        this(
            repository,
            properties,
            idempotencyRepository,
            objectMapper,
            clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC(),
            idempotencyPropertiesProvider != null
                ? idempotencyPropertiesProvider.getIfAvailable(IdempotencyProperties::new)
                : new IdempotencyProperties(),
            auditServiceProvider != null ? auditServiceProvider.getIfAvailable() : null
        );
    }

    public AgentKillSwitchService(
        AgentKillSwitchRepositoryPort repository,
        KillSwitchProperties properties,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        Clock clock,
        IdempotencyProperties idempotencyProperties,
        AuditService auditService
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        IdempotencyProperties props = Objects.requireNonNull(
            idempotencyProperties,
            "idempotencyProperties must not be null"
        );
        this.idempotencyStore = new IdempotencyStore(
            this.clock,
            props.getTtlDuration(),
            Objects.requireNonNull(idempotencyRepository, "idempotencyRepository must not be null"),
            Objects.requireNonNull(objectMapper, "objectMapper must not be null"),
            props.getMaxInMemoryEntries()
        );
        this.auditService = auditService;
    }

    public boolean isFeatureEnabled() {
        return properties.isEnabled();
    }

    @Transactional(readOnly = true)
    public boolean isAgentBlocked(String agentId) {
        if (!properties.isEnabled()) {
            return false;
        }
        if (agentId == null || agentId.isBlank()) {
            return false;
        }
        return repository.isEngaged(agentId);
    }

    @Transactional
    public AgentKillSwitch engage(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String agentId,
        String reason
    ) {
        requireFeatureEnabled();
        AgentKillSwitch.validateIdentifier(agentId, "agentId");
        AgentKillSwitch.validateIdentifier(actorId, "actorId");
        AgentKillSwitch.validateReason(reason);
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String normalizedReason = reason.trim();
        String fp = IdempotencyStore.fingerprint(
            "killswitch:engage:" + actorId + "|" + agentId + "|" + normalizedReason
        );
        return idempotencyStore.executeScoped(
            "killswitch:engage:" + actorId,
            idempotencyKey,
            fp,
            AgentKillSwitch.class,
            () -> {
                Instant now = clock.instant();
                AgentKillSwitch updated = repository.findByAgentId(agentId)
                    .map(existing -> existing.withEngaged(normalizedReason, actorId, now))
                    .orElseGet(() -> AgentKillSwitch.engageNew(agentId, normalizedReason, actorId, now));
                AgentKillSwitch saved = repository.save(updated);
                recordAudit("AGENT_KILL_SWITCH_ENGAGED", agentId, actorId, normalizedReason, true, fapiInteractionId, validTraceparent);
                return saved;
            }
        );
    }

    @Transactional
    public AgentKillSwitch release(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String agentId,
        String reason
    ) {
        requireFeatureEnabled();
        AgentKillSwitch.validateIdentifier(agentId, "agentId");
        AgentKillSwitch.validateIdentifier(actorId, "actorId");
        AgentKillSwitch.validateReason(reason);
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String normalizedReason = reason.trim();
        String fp = IdempotencyStore.fingerprint(
            "killswitch:release:" + actorId + "|" + agentId + "|" + normalizedReason
        );
        return idempotencyStore.executeScoped(
            "killswitch:release:" + actorId,
            idempotencyKey,
            fp,
            AgentKillSwitch.class,
            () -> {
                Instant now = clock.instant();
                AgentKillSwitch updated = repository.findByAgentId(agentId)
                    .map(existing -> existing.withReleased(normalizedReason, actorId, now))
                    .orElseGet(() -> AgentKillSwitch.releaseNew(agentId, normalizedReason, actorId, now));
                AgentKillSwitch saved = repository.save(updated);
                recordAudit("AGENT_KILL_SWITCH_RELEASED", agentId, actorId, normalizedReason, false, fapiInteractionId, validTraceparent);
                return saved;
            }
        );
    }

    @Transactional(readOnly = true)
    public AgentKillSwitch getStatus(String agentId) {
        requireFeatureEnabled();
        AgentKillSwitch.validateIdentifier(agentId, "agentId");
        return repository.findByAgentId(agentId)
            .orElseGet(() -> AgentKillSwitch.disengaged(agentId, clock.instant()));
    }

    private void requireFeatureEnabled() {
        if (!properties.isEnabled()) {
            throw new KillSwitchFeatureDisabledException(
                "Per-agent Murabaha kill switch is disabled (MSF_KILL_SWITCH_ENABLED=false)"
            );
        }
    }

    private void recordAudit(
        String eventType,
        String agentId,
        String actorId,
        String reason,
        boolean engaged,
        String fapiInteractionId,
        String traceparent
    ) {
        if (auditService == null) {
            return;
        }
        auditService.recordUnifiedAudit(
            AuditService.EVENT_SECURITY_AUDIT,
            AuditService.DEFAULT_SOURCE,
            AuditService.DEFAULT_MANDATE_REF,
            eventType,
            agentId,
            actorId,
            null,
            fapiInteractionId,
            null,
            traceparent,
            AuditService.OUTCOME_ALLOWED,
            reason,
            Map.of("agentId", agentId, "engaged", engaged)
        );
    }
}
