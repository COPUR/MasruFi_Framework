package com.masrufi.framework.application.murabaha;

import com.masrufi.framework.application.service.IdempotencyConflictException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Thread-safe idempotency store with a 24h replay window, fingerprint conflict detection,
 * and automatic compensation (no entry retained if execution fails).
 */
public class IdempotencyStore {

    private record Entry(String requestFingerprint, Object response, Instant expiresAt) {}

    private final Clock clock;
    private final Duration ttl;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> keyLocks = new ConcurrentHashMap<>();

    public IdempotencyStore(Clock clock, Duration ttl) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.ttl = Objects.requireNonNull(ttl, "ttl must not be null");
    }

    @SuppressWarnings("unchecked")
    public <T> T execute(String idempotencyKey, String requestFingerprint, Supplier<T> action) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key must not be blank");
        }
        Objects.requireNonNull(requestFingerprint, "requestFingerprint must not be null");
        Objects.requireNonNull(action, "action must not be null");

        Object lock = keyLocks.computeIfAbsent(idempotencyKey, ignored -> new Object());
        synchronized (lock) {
            Instant now = clock.instant();
            Entry existing = entries.get(idempotencyKey);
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
            entries.put(idempotencyKey, new Entry(requestFingerprint, result, now.plus(ttl)));
            return result;
        }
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
