package com.masrufi.framework.application.murabaha;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort.DurableIdempotencyRecord;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Thread-safe, durable idempotency store with a 24h replay window, fingerprint conflict detection,
 * and deterministic replay of committed Sharia compliance rejections (422).
 */
public class IdempotencyStore {

    private static final int DEFAULT_MAX_IN_MEMORY_ENTRIES = 10_000;
    private static final String SHARIA_REJECTION_TYPE = "SHARIA_REJECTION";

    private record Entry(String requestFingerprint, Object response, Instant expiresAt) {}

    private final Clock clock;
    private final Duration ttl;
    private final IdempotencyRepositoryPort durableRepository;
    private final ObjectMapper objectMapper;
    private final Map<String, Entry> memoryEntries;
    private final ConcurrentHashMap<String, Object> keyLocks = new ConcurrentHashMap<>();

    public IdempotencyStore(Clock clock, Duration ttl) {
        this(clock, ttl, null, null, DEFAULT_MAX_IN_MEMORY_ENTRIES);
    }

    public IdempotencyStore(
        Clock clock,
        Duration ttl,
        IdempotencyRepositoryPort durableRepository,
        ObjectMapper objectMapper
    ) {
        this(clock, ttl, durableRepository, objectMapper, DEFAULT_MAX_IN_MEMORY_ENTRIES);
    }

    public IdempotencyStore(
        Clock clock,
        Duration ttl,
        IdempotencyRepositoryPort durableRepository,
        ObjectMapper objectMapper,
        int maxInMemoryEntries
    ) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.ttl = Objects.requireNonNull(ttl, "ttl must not be null");
        this.durableRepository = durableRepository;
        this.objectMapper = objectMapper;
        int capacity = Math.max(1, maxInMemoryEntries);
        this.memoryEntries = new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > capacity;
            }
        };
    }

    @SuppressWarnings("unchecked")
    public <T> T execute(String idempotencyKey, String requestFingerprint, Supplier<T> action) {
        validateInputs(idempotencyKey, requestFingerprint, action);
        Object lock = keyLocks.computeIfAbsent(idempotencyKey, ignored -> new Object());
        try {
            synchronized (lock) {
                Instant now = clock.instant();
                Entry existing;
                synchronized (memoryEntries) {
                    evictExpiredLocked(now);
                    existing = memoryEntries.get(idempotencyKey);
                }
                if (existing != null && now.isBefore(existing.expiresAt())) {
                    if (!existing.requestFingerprint().equals(requestFingerprint)) {
                        throw new IdempotencyConflictException(
                            idempotencyKey,
                            "Idempotency-Key was already used with a different request payload"
                        );
                    }
                    return (T) existing.response();
                }

                T result = action.get();
                synchronized (memoryEntries) {
                    memoryEntries.put(idempotencyKey, new Entry(requestFingerprint, result, now.plus(ttl)));
                }
                return result;
            }
        } finally {
            keyLocks.remove(idempotencyKey, lock);
        }
    }

    public <T> T executeScoped(
        String scope,
        String idempotencyKey,
        String requestFingerprint,
        Class<T> responseType,
        Supplier<T> action
    ) {
        if (scope == null || scope.isBlank()) {
            throw new IllegalArgumentException("Idempotency scope must not be blank");
        }
        validateInputs(idempotencyKey, requestFingerprint, action);
        Objects.requireNonNull(responseType, "responseType must not be null");

        if (durableRepository == null || objectMapper == null) {
            return execute(scope + ":" + idempotencyKey, requestFingerprint, action);
        }

        Instant now = clock.instant();
        Optional<DurableIdempotencyRecord> existingOpt = durableRepository.findByScopeAndKeyForUpdate(
            scope,
            idempotencyKey
        );
        if (existingOpt.isPresent()) {
            DurableIdempotencyRecord existing = existingOpt.get();
            if (now.isBefore(existing.expiresAt())) {
                if (!existing.requestHash().equals(requestFingerprint)) {
                    throw new IdempotencyConflictException(
                        idempotencyKey,
                        "Idempotency-Key was already used with a different request payload"
                    );
                }
                if (SHARIA_REJECTION_TYPE.equals(existing.payloadType())) {
                    throw new ShariaComplianceException(existing.payloadJson());
                }
                return MurabahaDomainSnapshots.deserializeDomainObject(
                    existing.payloadJson(),
                    responseType,
                    objectMapper
                );
            }
            durableRepository.deleteAndFlush(existing.recordId());
        }

        String recordId = DurableIdempotencyRecord.buildRecordId(scope, idempotencyKey);
        try {
            T result = action.get();
            String payloadJson = MurabahaDomainSnapshots.serializeDomainObject(result, objectMapper);
            durableRepository.saveAndFlush(new DurableIdempotencyRecord(
                recordId,
                scope,
                idempotencyKey,
                requestFingerprint,
                200,
                responseType.getSimpleName(),
                payloadJson,
                now,
                now.plus(ttl)
            ));
            return result;
        } catch (ShariaComplianceException ex) {
            durableRepository.saveAndFlush(new DurableIdempotencyRecord(
                recordId,
                scope,
                idempotencyKey,
                requestFingerprint,
                422,
                SHARIA_REJECTION_TYPE,
                ex.getMessage(),
                now,
                now.plus(ttl)
            ));
            throw ex;
        }
    }

    private void evictExpiredLocked(Instant now) {
        Iterator<Map.Entry<String, Entry>> it = memoryEntries.entrySet().iterator();
        while (it.hasNext()) {
            if (!now.isBefore(it.next().getValue().expiresAt())) {
                it.remove();
            }
        }
    }

    private static void validateInputs(String idempotencyKey, String requestFingerprint, Supplier<?> action) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key must not be blank");
        }
        Objects.requireNonNull(requestFingerprint, "requestFingerprint must not be null");
        Objects.requireNonNull(action, "action must not be null");
    }

    public static String fingerprint(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
