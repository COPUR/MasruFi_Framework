package com.masrufi.framework.application.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitchEngagedException;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.KillSwitchFeatureDisabledException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.infrastructure.sharia.ResourceShariaRuleCatalog;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AgentKillSwitchDomainAndServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Test
    void domainRecordValidatesIdentifiersReasonAndTransitions() {
        AgentKillSwitch disengaged = AgentKillSwitch.disengaged("agent-1", NOW);
        assertFalse(disengaged.engaged());
        assertEquals("system", disengaged.updatedBy());
        assertNull(disengaged.engagedAt());
        assertNull(disengaged.releasedAt());

        AgentKillSwitch engaged = AgentKillSwitch.engageNew("agent-1", "  Anomaly detected  ", "auditor-1", NOW);
        assertTrue(engaged.engaged());
        assertEquals("Anomaly detected", engaged.reason());
        assertEquals("auditor-1", engaged.updatedBy());
        assertEquals(NOW, engaged.engagedAt());
        assertNull(engaged.releasedAt());

        Instant later = NOW.plusSeconds(60);
        AgentKillSwitch released = engaged.withReleased("Cleared by review", "admin-1", later);
        assertFalse(released.engaged());
        assertEquals("Cleared by review", released.reason());
        assertEquals("admin-1", released.updatedBy());
        assertEquals(NOW, released.engagedAt());
        assertEquals(later, released.releasedAt());

        AgentKillSwitch reEngaged = released.withEngaged("Second halt", "auditor-2", later.plusSeconds(30));
        assertTrue(reEngaged.engaged());
        assertEquals(later.plusSeconds(30), reEngaged.engagedAt());
        assertEquals(later, reEngaged.releasedAt());

        assertThrows(IllegalArgumentException.class, () -> AgentKillSwitch.disengaged("bad agent id!", NOW));
        assertThrows(IllegalArgumentException.class, () -> AgentKillSwitch.engageNew("agent-1", "   ", "auditor-1", NOW));
        assertThrows(
            IllegalArgumentException.class,
            () -> AgentKillSwitch.engageNew("agent-1", "x".repeat(513), "auditor-1", NOW)
        );
        assertThrows(
            IllegalArgumentException.class,
            () -> new AgentKillSwitch("agent-1", true, "ok", "auditor-1", NOW, NOW, null, -1L)
        );
    }

    @Test
    void featureFlagDisabledByDefaultBypassesDbAndRejectsControlPlane() {
        AtomicInteger dbReads = new AtomicInteger();
        InMemoryKillSwitchRepo repo = new InMemoryKillSwitchRepo(dbReads);
        repo.save(AgentKillSwitch.engageNew("agent-1", "Pre-existing row", "auditor-1", NOW));

        KillSwitchProperties props = new KillSwitchProperties();
        assertFalse(props.isEnabled(), "MSF_KILL_SWITCH_ENABLED must default to false");

        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        AgentKillSwitchService service = new AgentKillSwitchService(
            repo,
            props,
            new InMemoryIdempotencyRepo(),
            mapper,
            FIXED_CLOCK,
            new IdempotencyProperties(),
            null
        );

        assertFalse(service.isFeatureEnabled());
        assertFalse(service.isAgentBlocked("agent-1"));
        assertEquals(0, dbReads.get(), "Disabled feature flag must not query DB");

        String fapiId = UUID.randomUUID().toString();
        assertThrows(
            KillSwitchFeatureDisabledException.class,
            () -> service.engage("idem-1", fapiId, TRACEPARENT, "auditor-1", "agent-1", "Halt")
        );
        assertThrows(
            KillSwitchFeatureDisabledException.class,
            () -> service.release("idem-2", fapiId, TRACEPARENT, "auditor-1", "agent-1", "Resume")
        );
        assertThrows(KillSwitchFeatureDisabledException.class, () -> service.getStatus("agent-1"));
    }

    @Test
    void enabledServicePersistsEngageReleaseIdempotencyAndBlocksMurabahaRequests() {
        AtomicInteger dbReads = new AtomicInteger();
        InMemoryKillSwitchRepo repo = new InMemoryKillSwitchRepo(dbReads);
        KillSwitchProperties props = new KillSwitchProperties();
        props.setEnabled(true);

        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        List<MurabahaOutboxEvent> emitted = new ArrayList<>();
        OutboxPublishPort outbox = new RecordingOutbox(emitted);
        AuditService auditService = AuditService.inMemoryBacked(outbox, mapper, FIXED_CLOCK);
        InMemoryIdempotencyRepo idemRepo = new InMemoryIdempotencyRepo();

        AgentKillSwitchService killSwitchService = new AgentKillSwitchService(
            repo,
            props,
            idemRepo,
            mapper,
            FIXED_CLOCK,
            new IdempotencyProperties(),
            auditService
        );

        assertTrue(killSwitchService.isFeatureEnabled());
        assertFalse(killSwitchService.isAgentBlocked(""));
        assertFalse(killSwitchService.isAgentBlocked("agent-1"));
        assertEquals(1, dbReads.get());

        AgentKillSwitch initial = killSwitchService.getStatus("agent-1");
        assertFalse(initial.engaged());
        assertEquals("NOT_ENGAGED", initial.reason());

        String fapiId = UUID.randomUUID().toString();
        AgentKillSwitch engaged = killSwitchService.engage(
            "ks-idem-1", fapiId, TRACEPARENT, "sharia-auditor-01", "agent-1", "Emergency stop"
        );
        assertTrue(engaged.engaged());
        assertEquals("sharia-auditor-01", engaged.updatedBy());
        assertTrue(killSwitchService.isAgentBlocked("agent-1"));
        assertNotNull(engaged.engagedAt());

        // Idempotent replay with same key & payload returns same state
        AgentKillSwitch replayed = killSwitchService.engage(
            "ks-idem-1", fapiId, TRACEPARENT, "sharia-auditor-01", "agent-1", "Emergency stop"
        );
        assertEquals(engaged.agentId(), replayed.agentId());
        assertTrue(replayed.engaged());

        // Different payload with same idempotency key raises 409 conflict
        assertThrows(
            IdempotencyConflictException.class,
            () -> killSwitchService.engage(
                "ks-idem-1", fapiId, TRACEPARENT, "sharia-auditor-01", "agent-1", "Different reason"
            )
        );

        // Verify MurabahaJourneyService blocks financing request with zero requested events
        InMemoryMandates mandates = new InMemoryMandates();
        InMemoryCases cases = new InMemoryCases();
        MurabahaJourneyService journeyService = new MurabahaJourneyService(
            new ResourceShariaRuleCatalog(mapper),
            mandates,
            cases,
            outbox,
            idemRepo,
            mapper,
            FIXED_CLOCK,
            null,
            killSwitchService
        );
        AgentMandate mandate = journeyService.createMandate(
            "mnd-idem-1", "agent-1", "agent-1", "cust-1",
            Set.of("msf:murabaha:request"), 500_000L, 1_000_000L, "AED",
            Set.of("VEHICLE"), NOW.plusSeconds(86_400)
        );
        assertThrows(
            AgentKillSwitchEngagedException.class,
            () -> journeyService.requestFinancing(
                "req-idem-1", fapiId, TRACEPARENT, "agent-1", mandate.getMandateId(), "cust-1",
                "VEHICLE", "Car", "sup-1", 100_000L, 5_000L, "AED", 12, "SB-MUR-2026.1"
            )
        );
        assertFalse(
            emitted.stream().anyMatch(e -> "evt.msf.murabaha.requested.v1".equals(e.ceType())),
            "Zero evt.msf.murabaha.requested.v1 events may be emitted when kill switch is engaged"
        );
        assertTrue(
            emitted.stream().anyMatch(
                e -> "evt.msf.murabaha.audit.v1".equals(e.ceType()) && e.payloadJson().contains("KILL_SWITCH_CHECK")
            ),
            "Expected DENIED KILL_SWITCH_CHECK audit event"
        );

        // Release kill switch -> request now succeeds
        AgentKillSwitch released = killSwitchService.release(
            "ks-rel-1", fapiId, TRACEPARENT, "platform-admin-01", "agent-1", "Cleared"
        );
        assertFalse(released.engaged());
        assertEquals("platform-admin-01", released.updatedBy());
        assertFalse(killSwitchService.isAgentBlocked("agent-1"));

        MurabahaFinancingCase created = journeyService.requestFinancing(
            "req-idem-1", fapiId, TRACEPARENT, "agent-1", mandate.getMandateId(), "cust-1",
            "VEHICLE", "Car", "sup-1", 100_000L, 5_000L, "AED", 12, "SB-MUR-2026.1"
        );
        assertNotNull(created.getCaseId());
        assertTrue(emitted.stream().anyMatch(e -> "evt.msf.murabaha.requested.v1".equals(e.ceType())));
    }

    private static final class InMemoryKillSwitchRepo implements AgentKillSwitchRepositoryPort {
        private final Map<String, AgentKillSwitch> store = new ConcurrentHashMap<>();
        private final AtomicInteger readCounter;

        private InMemoryKillSwitchRepo(AtomicInteger readCounter) {
            this.readCounter = readCounter;
        }

        @Override
        public boolean isEngaged(String agentId) {
            readCounter.incrementAndGet();
            AgentKillSwitch ks = store.get(agentId);
            return ks != null && ks.engaged();
        }

        @Override
        public Optional<AgentKillSwitch> findByAgentId(String agentId) {
            return Optional.ofNullable(store.get(agentId));
        }

        @Override
        public AgentKillSwitch save(AgentKillSwitch killSwitch) {
            store.put(killSwitch.agentId(), killSwitch);
            return killSwitch;
        }
    }

    private static final class InMemoryIdempotencyRepo implements IdempotencyRepositoryPort {
        private final Map<String, DurableIdempotencyRecord> map = new ConcurrentHashMap<>();

        @Override
        public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey) {
            return Optional.ofNullable(map.get(DurableIdempotencyRecord.buildRecordId(scope, idempotencyKey)));
        }

        @Override
        public DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord record) {
            map.put(record.recordId(), record);
            return record;
        }

        @Override
        public void deleteAndFlush(String recordId) {
            map.remove(recordId);
        }
    }

    private static final class InMemoryMandates implements AgentMandateRepositoryPort {
        private final Map<String, AgentMandate> map = new ConcurrentHashMap<>();

        @Override
        public AgentMandate save(AgentMandate mandate) {
            map.put(mandate.getMandateId(), mandate);
            return mandate;
        }

        @Override
        public Optional<AgentMandate> findById(String mandateId) {
            return Optional.ofNullable(map.get(mandateId));
        }

        @Override
        public Optional<AgentMandate> findByIdForUpdate(String mandateId) {
            return Optional.ofNullable(map.get(mandateId));
        }

        @Override
        public List<String> findMandateIdsByAgentId(String agentId) {
            return map.values().stream()
                .filter(m -> m.getAgentId().equals(agentId))
                .map(AgentMandate::getMandateId)
                .toList();
        }
    }

    private static final class InMemoryCases implements MurabahaCaseRepositoryPort {
        private final Map<String, MurabahaFinancingCase> map = new ConcurrentHashMap<>();

        @Override
        public MurabahaFinancingCase save(MurabahaFinancingCase financingCase) {
            map.put(financingCase.getCaseId(), financingCase);
            return financingCase;
        }

        @Override
        public Optional<MurabahaFinancingCase> findById(String caseId) {
            return Optional.ofNullable(map.get(caseId));
        }

        @Override
        public Optional<MurabahaFinancingCase> findByIdForUpdate(String caseId) {
            return Optional.ofNullable(map.get(caseId));
        }

        @Override
        public List<MurabahaFinancingCase> findByMandateIdForUpdate(String mandateId) {
            return map.values().stream().filter(c -> c.getMandateId().equals(mandateId)).toList();
        }
    }

    private static final class RecordingOutbox implements OutboxPublishPort {
        private final List<MurabahaOutboxEvent> emitted;

        private RecordingOutbox(List<MurabahaOutboxEvent> emitted) {
            this.emitted = emitted;
        }

        @Override
        public PublishConfirmation publish(MurabahaOutboxEvent event) {
            emitted.add(event);
            return new PublishConfirmation(event.ceId(), NOW);
        }

        @Override
        public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
            return List.of();
        }

        @Override
        public List<MurabahaOutboxEvent> findAll() {
            return List.copyOf(emitted);
        }

        @Override
        public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
            return List.of();
        }
    }
}
