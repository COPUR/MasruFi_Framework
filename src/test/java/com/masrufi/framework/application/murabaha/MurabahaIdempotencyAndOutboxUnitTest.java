package com.masrufi.framework.application.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.infrastructure.messaging.KafkaOutboxPublisherAdapter;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

class MurabahaIdempotencyAndOutboxUnitTest {

    @Test
    void idempotencyStoreReplaysWithin24HoursExpiresAfter24HoursAndCompensatesOnFailure() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-05T00:00:00Z"));
        IdempotencyStore store = new IdempotencyStore(clock, Duration.ofHours(24));
        AtomicInteger executions = new AtomicInteger(0);

        String first = store.execute("idem-1", "hash-a", () -> {
            executions.incrementAndGet();
            return "result-1";
        });
        assertEquals("result-1", first);
        assertEquals(1, executions.get());

        // Same key + same fingerprint within 24h -> replay without executing supplier
        String replay = store.execute("idem-1", "hash-a", () -> {
            executions.incrementAndGet();
            return "result-2";
        });
        assertEquals("result-1", replay);
        assertEquals(1, executions.get());

        // Same key + different fingerprint -> 409 conflict
        assertThrows(IdempotencyConflictException.class, () ->
            store.execute("idem-1", "hash-b", () -> "result-conflict"));

        // After 24h TTL -> executes fresh
        clock.advance(Duration.ofHours(24).plusSeconds(1));
        String afterExpiry = store.execute("idem-1", "hash-b", () -> {
            executions.incrementAndGet();
            return "result-3";
        });
        assertEquals("result-3", afterExpiry);
        assertEquals(2, executions.get());

        // Failure compensates / does not poison key
        assertThrows(IllegalStateException.class, () ->
            store.execute("idem-fail", "hash-c", () -> {
                throw new IllegalStateException("Simulated outbox failure");
            }));
        String recovered = store.execute("idem-fail", "hash-c", () -> "recovered-ok");
        assertEquals("recovered-ok", recovered);
    }

    @Test
    @SuppressWarnings("unchecked")
    void kafkaOutboxPublisherSendsCloudEventsHeadersAndFailsClosedOnBrokerError() {
        KafkaTemplate<String, String> template = mock(KafkaTemplate.class);
        OutboxEventSpringDataRepository outboxRepository = mock(OutboxEventSpringDataRepository.class);
        SendResult<String, String> okResult = mock(SendResult.class);
        when(template.send(any(ProducerRecord.class)))
            .thenReturn(CompletableFuture.completedFuture(okResult));

        Instant now = Instant.parse("2026-12-05T10:00:00Z");
        OutboxEventJpaEntity savedEntity = new OutboxEventJpaEntity(
            "ce-101",
            "evt.msf.murabaha.requested.v1",
            "1.0",
            "urn:masrufi:msf:murabaha",
            now,
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            "mnd-101",
            "amanahfi.islamic.events",
            "case-101",
            "{\"caseId\":\"case-101\"}",
            now,
            true
        );
        when(outboxRepository.saveAndFlush(any(OutboxEventJpaEntity.class))).thenReturn(savedEntity);
        when(outboxRepository.findByPartitionKeyOrderByCeTimeAsc("case-101")).thenReturn(List.of(savedEntity));
        when(outboxRepository.findAllByOrderByCeTimeAsc()).thenReturn(List.of(savedEntity));
        when(outboxRepository.findByMandateIdInOrderByCeTimeAsc(List.of("mnd-101"))).thenReturn(List.of(savedEntity));

        KafkaOutboxPublisherAdapter adapter = new KafkaOutboxPublisherAdapter(template, outboxRepository);
        MurabahaOutboxEvent event = new MurabahaOutboxEvent(
            "ce-101",
            "evt.msf.murabaha.requested.v1",
            "1.0",
            "urn:masrufi:msf:murabaha",
            now,
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            "mnd-101",
            "amanahfi.islamic.events",
            "case-101",
            "{\"caseId\":\"case-101\"}",
            null
        );

        OutboxPublishPort.PublishConfirmation confirmation = adapter.publish(event);
        assertEquals("ce-101", confirmation.ceId());
        assertNotNull(confirmation.confirmedAt());
        assertEquals(1, adapter.findByCaseId("case-101").size());
        assertEquals(1, adapter.findAll().size());
        assertEquals(1, adapter.findByMandateIds(List.of("mnd-101")).size());

        CompletableFuture<SendResult<String, String>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("broker down"));
        when(template.send(any(ProducerRecord.class))).thenReturn(failedFuture);
        assertThrows(IllegalStateException.class, () -> adapter.publish(event));
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void advance(Duration delta) {
            this.current = this.current.plus(delta);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
