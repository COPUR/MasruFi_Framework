package com.masrufi.framework.application.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.masrufi.framework.application.service.IdempotencyConflictException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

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
