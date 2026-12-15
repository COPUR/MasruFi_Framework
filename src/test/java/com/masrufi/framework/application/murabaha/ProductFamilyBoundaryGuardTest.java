package com.masrufi.framework.application.murabaha;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.masrufi.framework.domain.murabaha.journey.ProductFamilyBoundaryViolationException;
import com.masrufi.framework.infrastructure.messaging.JpaOutboxPublisherAdapter;
import com.masrufi.framework.infrastructure.messaging.KafkaOutboxPublisherAdapter;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

class ProductFamilyBoundaryGuardTest {

    private static final Instant NOW = Instant.parse("2026-12-15T04:00:00Z");
    private static final String VALID_TP = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Test
    void validatesPropertiesDefaultsAndBounds() {
        ProductFamilyBoundaryProperties props = new ProductFamilyBoundaryProperties();
        assertTrue(props.isEnabled());
        assertEquals("MSF", props.getFamilyCode());
        assertEquals("amanahfi.islamic.events", props.getAllowedTopic());
        assertEquals("evt.msf.", props.getAllowedCeTypePrefix());
        assertEquals("urn:masrufi:msf:", props.getAllowedCeSourcePrefix());
        assertEquals("/api/v1/msf", props.getAllowedApiPrefix());
        assertTrue(props.getAllowedOutboundHosts().isEmpty());
        assertEquals(10, props.getIoBudget().getMaxDbQueries());
        assertEquals(500L, props.getIoBudget().getMaxLatencyMs());

        props.setAllowedOutboundHosts(List.of("  Internal.MSF.Local "));
        assertEquals(List.of("internal.msf.local"), props.getAllowedOutboundHosts());

        assertThrows(IllegalArgumentException.class, () -> props.setFamilyCode(" "));
        assertThrows(IllegalArgumentException.class, () -> props.setAllowedTopic(null));
        assertThrows(IllegalArgumentException.class, () -> props.setAllowedCeTypePrefix(""));
        assertThrows(IllegalArgumentException.class, () -> props.setAllowedCeSourcePrefix(" "));
        assertThrows(IllegalArgumentException.class, () -> props.setAllowedApiPrefix("api/v1/msf"));
        assertThrows(IllegalArgumentException.class, () -> props.setAllowedOutboundHosts(null));
        assertThrows(IllegalArgumentException.class, () -> props.setAllowedOutboundHosts(List.of(" ")));
        assertThrows(IllegalArgumentException.class, () -> props.setIoBudget(null));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxDbQueries(0));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxDbQueries(101));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxLatencyMs(9L));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxLatencyMs(10_001L));
    }

    @Test
    void enforcesInboundOutboxOutboundUriAndMappingBoundariesAndEmitsMetrics() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ProductFamilyBoundaryProperties props = new ProductFamilyBoundaryProperties();
        ProductFamilyBoundaryGuard guard = new ProductFamilyBoundaryGuard(props, registry);

        // Inbound family header: absent/blank/MSF allowed; foreign family rejected
        assertDoesNotThrow(() -> guard.assertDeclaredFamilyAllowed(null, "/api/v1/msf/mandates"));
        assertDoesNotThrow(() -> guard.assertDeclaredFamilyAllowed("  ", "/api/v1/msf/mandates"));
        assertDoesNotThrow(() -> guard.assertDeclaredFamilyAllowed("MSF", "/api/v1/msf/mandates"));
        ProductFamilyBoundaryViolationException headerEx = assertThrows(
            ProductFamilyBoundaryViolationException.class,
            () -> guard.assertDeclaredFamilyAllowed("OPF", "/api/v1/msf/mandates")
        );
        assertEquals("inbound_header", headerEx.getVector());

        // Outbox event: valid MSF passes; foreign topic / ceType / ceSource rejected
        assertDoesNotThrow(() -> guard.assertOutboxEventAllowed(
            event("amanahfi.islamic.events", "evt.msf.murabaha.requested.v1", "urn:masrufi:msf:murabaha")
        ));
        assertThrows(ProductFamilyBoundaryViolationException.class, () -> guard.assertOutboxEventAllowed(
            event("opf.openfinance.events", "evt.msf.murabaha.requested.v1", "urn:masrufi:msf:murabaha")
        ));
        assertThrows(ProductFamilyBoundaryViolationException.class, () -> guard.assertOutboxEventAllowed(
            event("amanahfi.islamic.events", "evt.opf.consent.created.v1", "urn:masrufi:msf:murabaha")
        ));
        assertThrows(ProductFamilyBoundaryViolationException.class, () -> guard.assertOutboxEventAllowed(
            event("amanahfi.islamic.events", "evt.msf.murabaha.requested.v1", "urn:masrufi:cbdc:mint")
        ));

        // Outbound URI: empty allowlist blocks any host; non-http scheme blocks; allowlisted host passes
        assertThrows(ProductFamilyBoundaryViolationException.class, () ->
            guard.assertOutboundUriAllowed(URI.create("https://cbdc.masrufi.internal/mint")));
        assertThrows(ProductFamilyBoundaryViolationException.class, () ->
            guard.assertOutboundUriAllowed(URI.create("ftp://files.internal/data")));
        props.setAllowedOutboundHosts(List.of("internal.msf.local"));
        assertDoesNotThrow(() -> guard.assertOutboundUriAllowed(URI.create("https://Internal.MSF.Local/check")));

        // Mapping prefix check
        assertDoesNotThrow(() -> guard.assertMurabahaMappingAllowed("/api/v1/msf/murabaha/requests"));
        assertThrows(ProductFamilyBoundaryViolationException.class, () ->
            guard.assertMurabahaMappingAllowed("/api/v1/opf/consents"));
        assertThrows(ProductFamilyBoundaryViolationException.class, () ->
            guard.assertMurabahaMappingAllowed(null));

        assertTrue(registry.counter("msf.product_family_boundary.checks", "family", "MSF", "vector", "inbound_header").count() >= 4.0);
        assertEquals(1.0, registry.counter("msf.product_family_boundary.violations", "family", "MSF", "vector", "inbound_header").count());
        assertEquals(3.0, registry.counter("msf.product_family_boundary.violations", "family", "MSF", "vector", "outbox_event").count());
        assertEquals(2.0, registry.counter("msf.product_family_boundary.violations", "family", "MSF", "vector", "outbound_http").count());
        assertEquals(2.0, registry.counter("msf.product_family_boundary.violations", "family", "MSF", "vector", "api_mapping").count());

        // Kill-switch rollback flag disables checks immediately
        props.setEnabled(false);
        assertFalse(guard.isEnabled());
        assertDoesNotThrow(() -> guard.assertDeclaredFamilyAllowed("OPF", "/api/v1/msf/mandates"));
        assertDoesNotThrow(() -> guard.assertOutboxEventAllowed(
            event("opf.events", "evt.opf.consent.v1", "urn:masrufi:opf:consent")
        ));
        assertDoesNotThrow(() -> guard.assertOutboundUriAllowed(URI.create("https://cbdc.masrufi.internal/mint")));
        assertDoesNotThrow(() -> guard.assertMurabahaMappingAllowed("/api/v1/opf/consents"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void outboxAdaptersRejectCrossFamilyEventsBeforeTouchingRepositoryOrKafka() {
        OutboxEventSpringDataRepository repo = mock(OutboxEventSpringDataRepository.class);
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        ProductFamilyBoundaryGuard guard = new ProductFamilyBoundaryGuard();

        JpaOutboxPublisherAdapter jpaAdapter = new JpaOutboxPublisherAdapter(
            repo, new MurabahaOutboxProperties(), guard
        );
        KafkaOutboxPublisherAdapter kafkaAdapter = new KafkaOutboxPublisherAdapter(
            kafkaTemplate, repo, new MurabahaOutboxProperties(), guard
        );

        MurabahaOutboxEvent foreignEvent = event(
            "cbdc.dirham.events", "evt.cbdc.mint.v1", "urn:masrufi:cbdc:ledger"
        );
        assertThrows(ProductFamilyBoundaryViolationException.class, () -> jpaAdapter.publish(foreignEvent));
        assertThrows(ProductFamilyBoundaryViolationException.class, () -> kafkaAdapter.publish(foreignEvent));
        verifyNoInteractions(repo, kafkaTemplate);
    }

    private static MurabahaOutboxEvent event(String topic, String ceType, String ceSource) {
        return new MurabahaOutboxEvent(
            "ce-boundary-1",
            ceType,
            "1.0",
            ceSource,
            NOW,
            VALID_TP,
            "mnd-boundary-1",
            topic,
            "case-boundary-1",
            "{}",
            null
        );
    }
}
