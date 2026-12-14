package com.masrufi.framework.application.murabaha;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitchEngagedException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages per-agent Murabaha kill-switch engagement, release, and runtime guardrail enforcement.
 */
@Service
public class AgentKillSwitchService {

    private static final String DEFAULT_RULE_VERSION = "SB-MUR-2026.1";

    private final AgentKillSwitchRepositoryPort repository;
    private final AgentKillSwitchProperties properties;
    private final OutboxPublishPort outboxPublisher;
    private final IdempotencyStore idempotencyStore;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public AgentKillSwitchService(
        AgentKillSwitchRepositoryPort repository,
        AgentKillSwitchProperties properties,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider,
        ObjectProvider<IdempotencyProperties> idempotencyPropertiesProvider
    ) {
        this(
            repository,
            properties,
            outboxPublisher,
            idempotencyRepository,
            objectMapper,
            clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC(),
            idempotencyPropertiesProvider != null
                ? idempotencyPropertiesProvider.getIfAvailable(IdempotencyProperties::new)
                : new IdempotencyProperties()
        );
    }

    public AgentKillSwitchService(
        AgentKillSwitchRepositoryPort repository,
        AgentKillSwitchProperties properties,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        Clock clock,
        IdempotencyProperties idempotencyProperties
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.outboxPublisher = Objects.requireNonNull(outboxPublisher, "outboxPublisher must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        IdempotencyProperties props = Objects.requireNonNull(
            idempotencyProperties,
            "idempotencyProperties must not be null"
        );
        this.idempotencyStore = new IdempotencyStore(
            this.clock,
            props.getTtlDuration(),
            Objects.requireNonNull(idempotencyRepository, "idempotencyRepository must not be null"),
            this.objectMapper,
            props.getMaxInMemoryEntries()
        );
    }

    @Transactional
    public AgentKillSwitch engage(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String targetAgentId,
        String reason
    ) {
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint("ks:engage:" + actorId + "|" + targetAgentId + "|" + reason);
        return idempotencyStore.executeScoped(
            "killswitch:engage:" + actorId,
            idempotencyKey,
            fp,
            AgentKillSwitch.class,
            () -> {
                Instant now = clock.instant();
                AgentKillSwitch ks = repository.findByAgentIdForUpdate(targetAgentId)
                    .map(existing -> {
                        existing.engage(reason, actorId, now);
                        return existing;
                    })
                    .orElseGet(() -> AgentKillSwitch.engageNew(targetAgentId, reason, actorId, now));
                AgentKillSwitch saved = repository.save(ks);
                emitAudit(targetAgentId, actorId, "KILL_SWITCH_ENGAGED", "DENIED", fapiInteractionId, validTraceparent, now);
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
        String targetAgentId,
        String reason
    ) {
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint("ks:release:" + actorId + "|" + targetAgentId + "|" + reason);
        return idempotencyStore.executeScoped(
            "killswitch:release:" + actorId,
            idempotencyKey,
            fp,
            AgentKillSwitch.class,
            () -> {
                Instant now = clock.instant();
                AgentKillSwitch ks = repository.findByAgentIdForUpdate(targetAgentId)
                    .orElseGet(() -> AgentKillSwitch.engageNew(targetAgentId, reason, actorId, now));
                ks.release(reason, actorId, now);
                AgentKillSwitch saved = repository.save(ks);
                emitAudit(targetAgentId, actorId, "KILL_SWITCH_RELEASED", "ALLOWED", fapiInteractionId, validTraceparent, now);
                return saved;
            }
        );
    }

    @Transactional(readOnly = true)
    public AgentKillSwitch getStatus(String targetAgentId) {
        if (targetAgentId == null || targetAgentId.isBlank()) {
            throw new IllegalArgumentException("agentId must not be blank");
        }
        return repository.findByAgentId(targetAgentId)
            .orElseGet(() -> AgentKillSwitch.disengagedSnapshot(targetAgentId));
    }

    @Transactional(readOnly = true)
    public void assertAgentAllowed(String agentId) {
        if (!properties.isEnabled()) {
            return;
        }
        if (repository.isEngaged(agentId)) {
            throw new AgentKillSwitchEngagedException(agentId);
        }
    }

    private void emitAudit(
        String targetAgentId,
        String actorId,
        String stage,
        String outcome,
        String fapiInteractionId,
        String traceparent,
        Instant occurredAt
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("caseId", "agent-kill-switch");
        payload.put("mandateId", targetAgentId);
        payload.put("actorId", actorId);
        payload.put("actorType", "SHARIA_AUDITOR");
        payload.put("decisionStage", stage);
        payload.put("outcome", outcome);
        payload.put("shariaRuleVersion", DEFAULT_RULE_VERSION);
        payload.put("fapiInteractionId", fapiInteractionId);
        payload.put("occurredAt", occurredAt.toString());
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize kill-switch audit event", ex);
        }
        outboxPublisher.publish(new MurabahaOutboxEvent(
            UUID.randomUUID().toString(),
            "evt.msf.murabaha.audit.v1",
            MurabahaJourneyService.CLOUD_EVENTS_SPEC,
            MurabahaJourneyService.CLOUD_EVENTS_SOURCE,
            occurredAt,
            traceparent,
            targetAgentId,
            MurabahaJourneyService.TOPIC_ISLAMIC_EVENTS,
            targetAgentId,
            json,
            null
        ));
    }
}
