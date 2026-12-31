package com.masrufi.framework.application.orchestration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.audit.SecurityAuditLogRecord;
import com.masrufi.framework.application.audit.SecurityAuditLogRepositoryPort;
import com.masrufi.framework.application.contracts.IslamicContractCatalogService;
import com.masrufi.framework.application.contracts.IslamicContractType;
import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.murabaha.ProductFamilyBoundaryGuard;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import com.masrufi.framework.domain.orchestration.ShariaOrchestrationStateException;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestration;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestrationNotFoundException;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestrationStatus;
import com.masrufi.framework.infrastructure.sharia.ResourceShariaRuleCatalog;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ShariaProductOrchestrationServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-31T10:00:00Z");
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    private static final String FAPI_ID = UUID.randomUUID().toString();

    private Map<String, AgentMandate> mandates;
    private Map<String, ShariaProductOrchestration> orchestrations;
    private List<MurabahaOutboxEvent> outboxEvents;
    private List<SecurityAuditLogRecord> auditRecords;
    private ShariaProductOrchestrationProperties properties;
    private SimpleMeterRegistry meterRegistry;
    private ShariaProductOrchestrationService service;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        this.mandates = new ConcurrentHashMap<>();
        this.orchestrations = new ConcurrentHashMap<>();
        this.outboxEvents = new CopyOnWriteArrayList<>();
        this.auditRecords = new CopyOnWriteArrayList<>();
        this.properties = new ShariaProductOrchestrationProperties();
        this.meterRegistry = new SimpleMeterRegistry();

        AgentMandate activeMandate = new AgentMandate(
            "mnd-orch-1",
            "agent-1",
            "cust-41",
            Set.of("msf:orchestration:initiate", "msf:murabaha:request"),
            1_000_000L,
            2_000_000L,
            "AED",
            Set.of("EQUIPMENT", "COMMODITY", "REAL_ESTATE", "VEHICLE"),
            FIXED_NOW.plusSeconds(86_400)
        );
        mandates.put(activeMandate.getMandateId(), activeMandate);

        AgentMandateRepositoryPort mandateRepo = new AgentMandateRepositoryPort() {
            @Override
            public AgentMandate save(AgentMandate mandate) {
                mandates.put(mandate.getMandateId(), mandate);
                return mandate;
            }

            @Override
            public Optional<AgentMandate> findById(String mandateId) {
                return Optional.ofNullable(mandates.get(mandateId));
            }

            @Override
            public Optional<AgentMandate> findByIdForUpdate(String mandateId) {
                return Optional.ofNullable(mandates.get(mandateId));
            }

            @Override
            public List<String> findMandateIdsByAgentId(String agentId) {
                return mandates.values().stream()
                    .filter(m -> m.getAgentId().equals(agentId))
                    .map(AgentMandate::getMandateId)
                    .toList();
            }
        };

        ShariaProductOrchestrationRepositoryPort orchRepo = new ShariaProductOrchestrationRepositoryPort() {
            @Override
            public ShariaProductOrchestration save(ShariaProductOrchestration orchestration) {
                orchestrations.put(orchestration.getOrchestrationId(), orchestration);
                return orchestration;
            }

            @Override
            public Optional<ShariaProductOrchestration> findById(String orchestrationId) {
                return Optional.ofNullable(orchestrations.get(orchestrationId));
            }

            @Override
            public Optional<ShariaProductOrchestration> findByIdForUpdate(String orchestrationId) {
                return Optional.ofNullable(orchestrations.get(orchestrationId));
            }

            @Override
            public List<ShariaProductOrchestration> findByCustomerId(String customerId) {
                return orchestrations.values().stream()
                    .filter(o -> o.getCustomerId().equals(customerId))
                    .toList();
            }
        };

        OutboxPublishPort outbox = new OutboxPublishPort() {
            @Override
            public PublishConfirmation publish(MurabahaOutboxEvent event) {
                outboxEvents.add(event);
                return new PublishConfirmation(event.ceId(), FIXED_NOW);
            }

            @Override
            public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
                return outboxEvents.stream().filter(e -> caseId.equals(e.partitionKey())).toList();
            }

            @Override
            public List<MurabahaOutboxEvent> findAll() {
                return List.copyOf(outboxEvents);
            }

            @Override
            public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
                return outboxEvents.stream().filter(e -> mandateIds.contains(e.mandateId())).toList();
            }
        };

        Map<String, IdempotencyRepositoryPort.DurableIdempotencyRecord> idemRecords = new ConcurrentHashMap<>();
        IdempotencyRepositoryPort idemRepo = new IdempotencyRepositoryPort() {
            @Override
            public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey) {
                return Optional.ofNullable(idemRecords.get(DurableIdempotencyRecord.buildRecordId(scope, idempotencyKey)));
            }

            @Override
            public DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord record) {
                idemRecords.put(record.recordId(), record);
                return record;
            }

            @Override
            public void deleteAndFlush(String recordId) {
                idemRecords.remove(recordId);
            }
        };

        SecurityAuditLogRepositoryPort auditRepo = new SecurityAuditLogRepositoryPort() {
            @Override
            public SecurityAuditLogRecord saveAndFlush(SecurityAuditLogRecord record) {
                auditRecords.add(record);
                return record;
            }

            @Override
            public List<SecurityAuditLogRecord> findByActorId(String actorId) {
                return auditRecords.stream().filter(r -> actorId.equals(r.actorId())).toList();
            }

            @Override
            public List<SecurityAuditLogRecord> findByEntityId(String entityId) {
                return auditRecords.stream().filter(r -> entityId.equals(r.entityId())).toList();
            }

            @Override
            public List<SecurityAuditLogRecord> findByEventType(String eventType) {
                return auditRecords.stream().filter(r -> eventType.equals(r.eventType())).toList();
            }

            @Override
            public List<SecurityAuditLogRecord> findAll() {
                return List.copyOf(auditRecords);
            }
        };

        AuditService auditService = new AuditService(auditRepo, outbox, mapper, clock);
        ShariaOrchestrationAuditRecorder auditRecorder = new ShariaOrchestrationAuditRecorder(auditService);

        this.service = new ShariaProductOrchestrationService(
            new IslamicContractCatalogService(),
            new ResourceShariaRuleCatalog(mapper),
            mandateRepo,
            orchRepo,
            outbox,
            idemRepo,
            auditRecorder,
            new ProductFamilyBoundaryGuard(),
            properties,
            mapper,
            clock,
            meterRegistry
        );
    }

    @Test
    void orchestratesFullLifecycleWithIdempotentReplayAndCompensatingReversal() {
        ShariaProductOrchestrationCommand cmd = new ShariaProductOrchestrationCommand(
            "IJARAH",
            "cust-41",
            "mnd-orch-1",
            "EQUIPMENT",
            "Commercial Solar Array Lease",
            250_000L,
            15_000L,
            "AED",
            "SB-MUR-2026.1",
            true,
            true
        );

        ShariaProductOrchestrationView first = service.initiateAndScreen("idem-init-1", FAPI_ID, TRACEPARENT, "agent-1", cmd);
        ShariaProductOrchestrationView replayed = service.initiateAndScreen("idem-init-1", FAPI_ID, TRACEPARENT, "agent-1", cmd);

        assertEquals(first.orchestrationId(), replayed.orchestrationId());
        assertEquals(ShariaProductOrchestrationStatus.SCREENED_COMPLIANT, first.status());
        assertEquals(IslamicContractType.IJARAH, first.contractType());
        assertEquals("AAOIFI FAS-8 / FAS-32", first.shariaStandard());
        assertEquals(265_000L, first.totalObligationMinor());
        assertEquals(1, orchestrations.size());

        ShariaProductOrchestrationCommand conflictingCmd = new ShariaProductOrchestrationCommand(
            "IJARAH", "cust-41", "mnd-orch-1", "EQUIPMENT", "Different Asset",
            300_000L, 15_000L, "AED", "SB-MUR-2026.1", true, true
        );
        assertThrows(
            IdempotencyConflictException.class,
            () -> service.initiateAndScreen("idem-init-1", FAPI_ID, TRACEPARENT, "agent-1", conflictingCmd)
        );

        ShariaProductOrchestrationView booked = service.bookOrchestration(
            "idem-book-1", FAPI_ID, TRACEPARENT, "agent-1", first.orchestrationId()
        );
        assertEquals(ShariaProductOrchestrationStatus.BOOKED, booked.status());
        assertNotNull(booked.bookedAt());

        ShariaProductOrchestrationView settled = service.settleOrchestration(
            "idem-settle-1", FAPI_ID, TRACEPARENT, "agent-1", first.orchestrationId()
        );
        assertEquals(ShariaProductOrchestrationStatus.SETTLED, settled.status());
        assertNotNull(settled.settledAt());

        ShariaProductOrchestrationView reversed = service.reverseOrchestration(
            "idem-rev-1", FAPI_ID, TRACEPARENT, "human-signer-01", first.orchestrationId(), "Customer withdrawal"
        );
        ShariaProductOrchestrationView reversedReplay = service.reverseOrchestration(
            "idem-rev-1", FAPI_ID, TRACEPARENT, "human-signer-01", first.orchestrationId(), "Customer withdrawal"
        );
        assertEquals(ShariaProductOrchestrationStatus.REVERSED, reversed.status());
        assertEquals(reversed.reversedAt(), reversedReplay.reversedAt());

        assertEquals(first.orchestrationId(), service.getOrchestration(first.orchestrationId()).orchestrationId());
        assertEquals(1, service.listOrchestrationsByCustomer("cust-41").size());

        List<String> eventTypes = outboxEvents.stream().map(MurabahaOutboxEvent::ceType).toList();
        assertTrue(eventTypes.contains(ShariaProductOrchestrationService.EVENT_ORCHESTRATION_INITIATED));
        assertTrue(eventTypes.contains(ShariaProductOrchestrationService.EVENT_ORCHESTRATION_BOOKED));
        assertTrue(eventTypes.contains(ShariaProductOrchestrationService.EVENT_ORCHESTRATION_SETTLED));
        assertTrue(eventTypes.contains(ShariaProductOrchestrationService.EVENT_ORCHESTRATION_REVERSED));
        assertEquals(1.0d, meterRegistry.counter("msf.product_orchestration.initiated", "contract_type", "IJARAH").count());
    }

    @Test
    void shariaAndMandateRejectionsFailClosedAndPersistDeniedAudit() {
        ShariaProductOrchestrationCommand qardWithProfit = new ShariaProductOrchestrationCommand(
            "QARD_HASSAN", "cust-41", "mnd-orch-1", "EQUIPMENT", "Zero Riba Loan",
            100_000L, 5_000L, "AED", "SB-MUR-2026.1", true, true
        );
        assertThrows(
            ShariaComplianceException.class,
            () -> service.initiateAndScreen("idem-qard-bad", FAPI_ID, TRACEPARENT, "agent-1", qardWithProfit)
        );

        ShariaProductOrchestrationCommand draftRule = new ShariaProductOrchestrationCommand(
            "MURABAHA", "cust-41", "mnd-orch-1", "COMMODITY", "Steel",
            100_000L, 5_000L, "AED", "SB-MUR-2025.0-DRAFT", true, true
        );
        assertThrows(
            ShariaComplianceException.class,
            () -> service.initiateAndScreen("idem-draft-bad", FAPI_ID, TRACEPARENT, "agent-1", draftRule)
        );

        ShariaProductOrchestrationCommand unknownRule = new ShariaProductOrchestrationCommand(
            "MURABAHA", "cust-41", "mnd-orch-1", "COMMODITY", "Steel",
            100_000L, 5_000L, "AED", "SB-UNKNOWN-9999", true, true
        );
        assertThrows(
            ShariaComplianceException.class,
            () -> service.initiateAndScreen("idem-unknown-rule", FAPI_ID, TRACEPARENT, "agent-1", unknownRule)
        );

        ShariaProductOrchestrationCommand prohibitedAsset = new ShariaProductOrchestrationCommand(
            "ISTISNA", "cust-41", "mnd-orch-1", "EQUIPMENT", "GAMBLING Kiosk",
            100_000L, 5_000L, "AED", "SB-MUR-2026.1", true, true
        );
        assertThrows(
            ShariaComplianceException.class,
            () -> service.initiateAndScreen("idem-prohibited", FAPI_ID, TRACEPARENT, "agent-1", prohibitedAsset)
        );

        ShariaProductOrchestrationCommand missingMandate = new ShariaProductOrchestrationCommand(
            "SALAM", "cust-41", "mnd-missing", "COMMODITY", "Dates Harvest",
            100_000L, 5_000L, "AED", "SB-MUR-2026.1", true, true
        );
        assertThrows(
            MandateViolationException.class,
            () -> service.initiateAndScreen("idem-missing-mnd", FAPI_ID, TRACEPARENT, "agent-1", missingMandate)
        );

        assertTrue(orchestrations.isEmpty(), "Rejected orchestrations must not write partial state");
        long deniedCount = auditRecords.stream().filter(r -> AuditService.OUTCOME_DENIED.equals(r.outcome())).count();
        assertEquals(5L, deniedCount);
    }

    @Test
    void enforcesFeatureToggleBoundedScopeAndLookupValidation() {
        assertTrue(ShariaProductOrchestrationService.boundedScope("msf:orch:book:", "short-id").length() <= 64);
        String longScope = ShariaProductOrchestrationService.boundedScope(
            "msf:orch:reverse:",
            "very-long-orchestration-identifier-exceeding-sixty-four-characters-for-hashing-verification"
        );
        assertTrue(longScope.length() <= 64);

        assertThrows(
            ShariaProductOrchestrationNotFoundException.class,
            () -> service.getOrchestration("orch-nonexistent")
        );
        assertThrows(IllegalArgumentException.class, () -> service.getOrchestration(" "));
        assertThrows(IllegalArgumentException.class, () -> service.listOrchestrationsByCustomer(" "));
        assertThrows(
            IllegalArgumentException.class,
            () -> service.reverseOrchestration("k1", FAPI_ID, TRACEPARENT, "actor", "orch-1", " ")
        );

        properties.setEnabled(false);
        properties.setRequireApprovedRuleVersion(true);
        ShariaProductOrchestrationProperties.IoBudget budget = new ShariaProductOrchestrationProperties.IoBudget();
        budget.setMaxDbQueries(10);
        budget.setMaxLatencyMs(400L);
        properties.setIoBudget(budget);
        assertEquals(10, properties.getIoBudget().getMaxDbQueries());
        assertEquals(400L, properties.getIoBudget().getMaxLatencyMs());

        assertThrows(
            ShariaOrchestrationStateException.class,
            () -> service.bookOrchestration("k2", FAPI_ID, TRACEPARENT, "agent-1", "orch-1")
        );
    }
}
