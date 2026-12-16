package com.masrufi.framework.application.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.audit.SecretRedactor;
import com.masrufi.framework.application.audit.SecurityAuditLogRecord;
import com.masrufi.framework.application.audit.SecurityAuditLogRepositoryPort;
import com.masrufi.framework.infrastructure.security.Fapi2AuthenticationFilter;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
import com.masrufi.framework.infrastructure.security.Fapi2SecurityProperties;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Pure-JVM unit tests for MSF-33 audit-trace attribution, secret redaction,
 * Layer 1/3 controls, and filter ProblemDetails scrubbing.
 */
class MurabahaObservabilityAndRedactionTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-16T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    @Test
    void secretRedactorStripsJwtDpopPemAndSecretPairsWithinBounds() {
        String raw = "Authorization: Bearer eyJhbGciOiJFUzI1NiJ9.c2VjcmV0.sig "
            + "DPoP eyJ0eXAiOiJkcG9wK2p3dCJ9.cGF5bG9hZA.sig2 "
            + "password=dbpass123 client_secret=\"super-secret\" "
            + "-----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBg==\n-----END PRIVATE KEY-----";

        String redacted = SecretRedactor.redact(raw);
        assertFalse(redacted.contains("eyJhbGciOiJFUzI1NiJ9"));
        assertFalse(redacted.contains("eyJ0eXAiOiJkcG9wK2p3dCJ9"));
        assertFalse(redacted.contains("dbpass123"));
        assertFalse(redacted.contains("super-secret"));
        assertFalse(redacted.contains("MIIEvQIBADANBg=="));
        assertTrue(redacted.contains("[REDACTED]"));
        assertTrue(redacted.contains("[REDACTED_PRIVATE_KEY]"));

        String oversized = "X".repeat(SecretRedactor.MAX_INPUT_LENGTH + 500);
        assertEquals(SecretRedactor.MAX_INPUT_LENGTH, SecretRedactor.redact(oversized).length());
    }

    @Test
    void auditServiceJourneyTracePersistsRuleVersionAndTraceAttributesWithoutDuplicateOutbox() throws Exception {
        List<SecurityAuditLogRecord> persisted = new ArrayList<>();
        List<MurabahaOutboxEvent> outboxEvents = new ArrayList<>();

        SecurityAuditLogRepositoryPort repo = new SecurityAuditLogRepositoryPort() {
            @Override
            public SecurityAuditLogRecord saveAndFlush(SecurityAuditLogRecord record) {
                persisted.add(record);
                return record;
            }

            @Override
            public List<SecurityAuditLogRecord> findByActorId(String actorId) {
                return List.of();
            }

            @Override
            public List<SecurityAuditLogRecord> findByEntityId(String entityId) {
                return persisted;
            }

            @Override
            public List<SecurityAuditLogRecord> findByEventType(String eventType) {
                return List.of();
            }

            @Override
            public List<SecurityAuditLogRecord> findAll() {
                return persisted;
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
                return List.of();
            }

            @Override
            public List<MurabahaOutboxEvent> findAll() {
                return outboxEvents;
            }

            @Override
            public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
                return List.of();
            }
        };
        AuditService auditService = new AuditService(repo, outbox, new ObjectMapper(), FIXED_CLOCK);

        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        SecurityAuditLogRecord rec = auditService.recordJourneyAuditTrace(
            "SHARIA_SCREENING",
            "mrb-case-1",
            "agent-1",
            UUID.randomUUID().toString(),
            traceparent,
            AuditService.OUTCOME_ALLOWED,
            "Murabaha screening Bearer eyJhbGciOiJFUzI1NiJ9.payload.sig",
            Map.of(
                "shariaRuleVersion", "SB-MUR-2026.1",
                "traceAttributes", Map.of(
                    "agent.id", "agent-1",
                    "mandate.id", "mnd-1"
                )
            )
        );

        assertNotNull(rec);
        assertEquals(1, persisted.size());
        assertTrue(outboxEvents.isEmpty(), "Journey audit trace must not emit duplicate outbox event");
        assertEquals(traceparent, rec.traceparent());
        assertFalse(rec.detailSummary().contains("eyJhbGciOiJFUzI1NiJ9"));
        JsonNode meta = new ObjectMapper().readTree(rec.metadataJson()).path("metadata");
        assertEquals("SB-MUR-2026.1", meta.path("shariaRuleVersion").asText());
        assertEquals("agent-1", meta.path("traceAttributes").path("agent.id").asText());
        assertEquals("mnd-1", meta.path("traceAttributes").path("mandate.id").asText());
    }

    @Test
    void observabilityPropertiesValidateBoundsAndFilterScrubsProblemDetails() throws Exception {
        MurabahaObservabilityProperties props = new MurabahaObservabilityProperties();
        assertTrue(props.isEnabled());
        assertTrue(props.isRedactSecrets());
        assertEquals(12, props.getIoBudget().getMaxDbQueries());
        assertEquals(500L, props.getIoBudget().getMaxLatencyMs());
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxDbQueries(0));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxLatencyMs(5L));

        ObservationRegistry registry = ObservationRegistry.create();
        List<Observation.Context> recordedObservations = new ArrayList<>();
        registry.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }

            @Override
            public void onStop(Observation.Context context) {
                recordedObservations.add(context);
            }
        });
        Observation.createNotStarted("msf.murabaha.journey", registry)
            .highCardinalityKeyValue("agent.id", "agent-1")
            .highCardinalityKeyValue("mandate.id", "mnd-1")
            .observe(() -> {});
        assertEquals(1, recordedObservations.size());

        Fapi2SecurityProperties secProps = new Fapi2SecurityProperties();
        secProps.setPublicKeysJson("{\"keys\":[]}");
        ObjectMapper mapper = new ObjectMapper();
        Fapi2AuthenticationFilter filter = new Fapi2AuthenticationFilter(
            mapper,
            new Fapi2JwsVerifier(mapper, secProps, FIXED_CLOCK)
        );
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/msf/murabaha/requests/mrb-1");
        String fakeJwt = "eyJhbGciOiJFUzI1NiJ9.c2VjcmV0.sig";
        request.addHeader("Authorization", "Bearer " + fakeJwt);
        request.addHeader("DPoP", fakeJwt);
        request.addHeader("X-FAPI-Interaction-ID", UUID.randomUUID().toString());
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());
        assertEquals(401, response.getStatus());
        assertFalse(response.getContentAsString().contains(fakeJwt));
    }
}
