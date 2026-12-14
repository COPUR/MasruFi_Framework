package com.masrufi.framework.application.idempotency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.idempotency.FinancialIdempotencyService;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.application.service.PaymentValidationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.PatternSyntaxException;
import org.junit.jupiter.api.Test;

class FinancialIdempotencyServiceTest {

    private record OperationReceipt(String transactionId, long amountMinor, String currency) {}

    @Test
    void executesReplaysDetectsConflictIsolatesPrincipalsAndExpiresCleanly() {
        AtomicReference<Instant> nowRef = new AtomicReference<>(Instant.parse("2026-12-11T08:00:00Z"));
        Clock clock = new Clock() {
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
                return nowRef.get();
            }
        };

        InMemoryIdempotencyRepository repo = new InMemoryIdempotencyRepository();
        IdempotencyProperties props = new IdempotencyProperties();
        props.setTtlHours(24);
        props.setMaxKeyLength(128);
        props.setRequireDurableStore(true);

        FinancialIdempotencyService service = new FinancialIdempotencyService(
            props,
            repo,
            new ObjectMapper().findAndRegisterModules(),
            clock
        );

        AtomicInteger executions = new AtomicInteger(0);
        String fp1 = FinancialIdempotencyService.fingerprint("payment:process|loan-1|borrower-1|500.00|USD");
        OperationReceipt first = service.executeFinancialOperation(
            "payment:process",
            "borrower-1",
            "idem-op-100",
            fp1,
            OperationReceipt.class,
            () -> new OperationReceipt("tx-" + executions.incrementAndGet(), 50_000L, "USD")
        );
        assertEquals("tx-1", first.transactionId());
        assertEquals(1, executions.get());

        // Identical key + principal + payload -> durable replay without re-running supplier
        OperationReceipt replay = service.executeFinancialOperation(
            "payment:process",
            "borrower-1",
            "idem-op-100",
            fp1,
            OperationReceipt.class,
            () -> new OperationReceipt("tx-" + executions.incrementAndGet(), 50_000L, "USD")
        );
        assertEquals("tx-1", replay.transactionId());
        assertEquals(1, executions.get());

        // Same key + principal + altered payload -> 409 IdempotencyConflictException
        String alteredFp = FinancialIdempotencyService.fingerprint("payment:process|loan-1|borrower-1|750.00|USD");
        assertThrows(
            IdempotencyConflictException.class,
            () -> service.executeFinancialOperation(
                "payment:process",
                "borrower-1",
                "idem-op-100",
                alteredFp,
                OperationReceipt.class,
                () -> new OperationReceipt("tx-" + executions.incrementAndGet(), 75_000L, "USD")
            )
        );
        assertEquals(1, executions.get());

        // Same key by a different principal executes independently without leaking borrower-1's record
        String fpOther = FinancialIdempotencyService.fingerprint("payment:process|loan-2|borrower-2|300.00|USD");
        OperationReceipt otherResult = service.executeFinancialOperation(
            "payment:process",
            "borrower-2",
            "idem-op-100",
            fpOther,
            OperationReceipt.class,
            () -> new OperationReceipt("tx-" + executions.incrementAndGet(), 30_000L, "USD")
        );
        assertEquals("tx-2", otherResult.transactionId());

        long locksBeforeLookup = repo.lookupLockCalls.get();
        Optional<FinancialIdempotencyService.IdempotencyRecordSummary> ownerLookup =
            service.lookupRecord("payment:process", "borrower-1", "idem-op-100");
        assertTrue(ownerLookup.isPresent());
        assertEquals(200, ownerLookup.get().outcomeStatus());
        assertEquals("OperationReceipt", ownerLookup.get().payloadType());
        assertTrue(service.lookupRecord("payment:process", "intruder-99", "idem-op-100").isEmpty());

        // lookupRecord must use non-locking findByScopeAndKey (safe in @Transactional(readOnly=true) on PostgreSQL),
        // never findByScopeAndKeyForUpdate
        assertEquals(locksBeforeLookup, repo.lookupLockCalls.get());
        assertTrue(repo.lookupReadCalls.get() >= 2);

        // After 24h TTL expiry, fresh execution succeeds and expired lookup returns empty
        nowRef.set(Instant.parse("2026-12-12T08:00:01Z"));
        assertFalse(service.lookupRecord("payment:process", "borrower-1", "idem-op-100").isPresent());
        OperationReceipt postExpiry = service.executeFinancialOperation(
            "payment:process",
            "borrower-1",
            "idem-op-100",
            fp1,
            OperationReceipt.class,
            () -> new OperationReceipt("tx-" + executions.incrementAndGet(), 50_000L, "USD")
        );
        assertEquals("tx-3", postExpiry.transactionId());
        assertEquals(3, executions.get());
    }

    @Test
    void enforcesPropertiesBoundsRegexValidationAndResourceScopedDeduplication() {
        IdempotencyProperties defaults = new IdempotencyProperties();
        assertTrue(defaults.isRequireDurableStore());
        assertEquals(128, defaults.getMaxKeyLength());
        assertThrows(IllegalArgumentException.class, () -> defaults.setMaxKeyLength(129));
        assertThrows(IllegalArgumentException.class, () -> defaults.setMaxKeyLength(15));
        assertThrows(PatternSyntaxException.class, () -> defaults.setKeyPattern("[unclosed"));

        InMemoryIdempotencyRepository repo = new InMemoryIdempotencyRepository();
        FinancialIdempotencyService service = new FinancialIdempotencyService(
            defaults,
            repo,
            new ObjectMapper().findAndRegisterModules(),
            Clock.systemUTC()
        );
        AtomicInteger calls = new AtomicInteger(0);
        String fp1 = FinancialIdempotencyService.fingerprint("wf|loan-9|250.00");
        OperationReceipt first = service.executeResourceScopedOperation(
            "loan:waterfall",
            "loan-9",
            "wf-shared-key",
            fp1,
            OperationReceipt.class,
            () -> new OperationReceipt("wf-" + calls.incrementAndGet(), 25_000L, "USD")
        );
        assertEquals("wf-1", first.transactionId());

        // Cross-actor conflict on shared resourceId + key throws 409
        String fp2 = FinancialIdempotencyService.fingerprint("wf|loan-9|300.00");
        assertThrows(
            IdempotencyConflictException.class,
            () -> service.executeResourceScopedOperation(
                "loan:waterfall",
                "loan-9",
                "wf-shared-key",
                fp2,
                OperationReceipt.class,
                () -> new OperationReceipt("wf-" + calls.incrementAndGet(), 30_000L, "USD")
            )
        );
        assertEquals(1, calls.get());
    }

    @Test
    void rejectsInvalidKeysAndFailsClosedWhenDurableStoreRequiredButMissing() {
        IdempotencyProperties props = new IdempotencyProperties();
        props.setMaxKeyLength(16);
        props.setRequireDurableStore(true);

        assertThrows(
            IllegalStateException.class,
            () -> new FinancialIdempotencyService(props, null, new ObjectMapper(), Clock.systemUTC())
        );

        FinancialIdempotencyService service = new FinancialIdempotencyService(
            props,
            new InMemoryIdempotencyRepository(),
            new ObjectMapper(),
            Clock.systemUTC()
        );
        assertThrows(
            PaymentValidationException.class,
            () -> service.executeFinancialOperation(
                "payment:process",
                "borrower-1",
                "bad key with spaces",
                "fp",
                String.class,
                () -> "ok"
            )
        );
        assertThrows(
            PaymentValidationException.class,
            () -> service.executeFinancialOperation(
                "payment:process",
                "borrower-1",
                "01234567890123456",
                "fp",
                String.class,
                () -> "ok"
            )
        );
        assertThrows(
            PaymentValidationException.class,
            () -> service.executeFinancialOperation(
                " ",
                "borrower-1",
                "valid-key",
                "fp",
                String.class,
                () -> "ok"
            )
        );
    }

    private static final class InMemoryIdempotencyRepository implements IdempotencyRepositoryPort {

        private final Map<String, DurableIdempotencyRecord> store = new HashMap<>();
        private final AtomicInteger lookupLockCalls = new AtomicInteger(0);
        private final AtomicInteger lookupReadCalls = new AtomicInteger(0);

        @Override
        public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey) {
            lookupLockCalls.incrementAndGet();
            return Optional.ofNullable(store.get(DurableIdempotencyRecord.buildRecordId(scope, idempotencyKey)));
        }

        @Override
        public Optional<DurableIdempotencyRecord> findByScopeAndKey(String scope, String idempotencyKey) {
            lookupReadCalls.incrementAndGet();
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
