package com.masrufi.framework.application.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort.DurableIdempotencyRecord;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitchEngagedException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AgentKillSwitchServiceTest {

    private InMemoryKillSwitchRepo killSwitchRepo;
    private InMemoryIdempotencyRepo idempotencyRepo;
    private InMemoryOutbox outbox;
    private AgentKillSwitchProperties properties;
    private AgentKillSwitchService service;

    @BeforeEach
    void setUp() {
        killSwitchRepo = new InMemoryKillSwitchRepo();
        idempotencyRepo = new InMemoryIdempotencyRepo();
        outbox = new InMemoryOutbox();
        properties = new AgentKillSwitchProperties();
        properties.setEnabled(true);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new AgentKillSwitchService(
            killSwitchRepo,
            properties,
            outbox,
            idempotencyRepo,
            mapper,
            Clock.fixed(Instant.parse("2026-12-15T02:00:00Z"), ZoneOffset.UTC),
            new IdempotencyProperties()
        );
    }

    @Test
    void engagesReleasesReplaysIdempotentlyAndEnforcesFeatureFlagRollback() {
        assertFalse(service.getStatus("agent-1").isEngaged());
        service.assertAgentAllowed("agent-1");

        AgentKillSwitch engaged = service.engage(
            "ks-eng-1",
            "11111111-1111-4111-8111-111111111111",
            null,
            "sharia-auditor-01",
            "agent-1",
            "Anomalous transaction velocity"
        );
        assertTrue(engaged.isEngaged());
        assertEquals("sharia-auditor-01", engaged.getEngagedBy());
        assertEquals(1, outbox.events.size());
        assertEquals("evt.msf.murabaha.audit.v1", outbox.events.get(0).ceType());

        // Idempotent replay returns cached state without emitting duplicate outbox event
        AgentKillSwitch replay = service.engage(
            "ks-eng-1",
            "11111111-1111-4111-8111-111111111111",
            null,
            "sharia-auditor-01",
            "agent-1",
            "Anomalous transaction velocity"
        );
        assertTrue(replay.isEngaged());
        assertEquals(1, outbox.events.size());

        // Guardrail blocks when feature flag is enabled
        assertThrows(AgentKillSwitchEngagedException.class, () -> service.assertAgentAllowed("agent-1"));

        // Instant rollback when feature flag is turned off
        properties.setEnabled(false);
        service.assertAgentAllowed("agent-1");
        properties.setEnabled(true);

        // Release re-allows agent
        AgentKillSwitch released = service.release(
            "ks-rel-1",
            "22222222-2222-4222-8222-222222222222",
            null,
            "sharia-auditor-01",
            "agent-1",
            "Verified clear"
        );
        assertFalse(released.isEngaged());
        assertEquals("sharia-auditor-01", released.getReleasedBy());
        service.assertAgentAllowed("agent-1");
        assertEquals(2, outbox.events.size());
    }

    @Test
    void validatesConfigurationBoundsAndBlankAgentId() {
        assertThrows(IllegalArgumentException.class, () -> service.getStatus(" "));
        assertThrows(IllegalArgumentException.class, () -> service.getStatus("a".repeat(65)));
        assertThrows(IllegalArgumentException.class, () -> properties.setIoBudget(null));
        assertThrows(IllegalArgumentException.class, () -> properties.getIoBudget().setMaxDbQueries(0));
        assertThrows(IllegalArgumentException.class, () -> properties.getIoBudget().setMaxLatencyMs(5L));
    }

    @Test
    void releaseOnMissingRowDoesNotFabricateStoredEngageRowAndPropagatesAdminActorType() {
        AgentKillSwitch unengaged = service.release(
            "ks-rel-missing",
            "33333333-3333-4333-8333-333333333333",
            null,
            "platform-admin-01",
            "ADMIN",
            "agent-never-engaged",
            "Precautionary reset"
        );
        assertFalse(unengaged.isEngaged());
        assertEquals("system", unengaged.getEngagedBy());
        assertEquals(Instant.EPOCH, unengaged.getEngagedAt());
        assertEquals("platform-admin-01", unengaged.getReleasedBy());
        assertTrue(killSwitchRepo.findByAgentId("agent-never-engaged").isEmpty());
        assertEquals(1, outbox.events.size());
        assertTrue(outbox.events.get(0).payloadJson().contains("\"actorType\":\"ADMIN\""));
    }

    private static final class InMemoryKillSwitchRepo implements AgentKillSwitchRepositoryPort {
        private final Map<String, AgentKillSwitch> store = new ConcurrentHashMap<>();

        @Override
        public Optional<AgentKillSwitch> findByAgentId(String agentId) {
            return Optional.ofNullable(store.get(agentId));
        }

        @Override
        public Optional<AgentKillSwitch> findByAgentIdForUpdate(String agentId) {
            return Optional.ofNullable(store.get(agentId));
        }

        @Override
        public boolean isEngaged(String agentId) {
            AgentKillSwitch ks = store.get(agentId);
            return ks != null && ks.isEngaged();
        }

        @Override
        public AgentKillSwitch save(AgentKillSwitch killSwitch) {
            store.put(killSwitch.getAgentId(), killSwitch);
            return killSwitch;
        }
    }

    private static final class InMemoryOutbox implements OutboxPublishPort {
        private final List<MurabahaOutboxEvent> events = new ArrayList<>();

        @Override
        public PublishConfirmation publish(MurabahaOutboxEvent event) {
            events.add(event);
            return new PublishConfirmation(event.ceId(), Instant.now());
        }

        @Override
        public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
            return events.stream().filter(e -> caseId.equals(e.partitionKey())).toList();
        }

        @Override
        public List<MurabahaOutboxEvent> findAll() {
            return List.copyOf(events);
        }

        @Override
        public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
            return events.stream().filter(e -> mandateIds.contains(e.mandateId())).toList();
        }
    }

    private static final class InMemoryIdempotencyRepo implements IdempotencyRepositoryPort {
        private final Map<String, DurableIdempotencyRecord> store = new ConcurrentHashMap<>();

        @Override
        public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey) {
            return Optional.ofNullable(store.get(DurableIdempotencyRecord.buildRecordId(scope, idempotencyKey)));
        }

        @Override
        public DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord record) {
            store.put(record.recordId(), record);
            return record;
        }

        @Override
        public void deleteAndFlush(String recordId) {
            store.remove(recordId);
        }
    }
}
