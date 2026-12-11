package com.masrufi.framework.application.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort.DurableIdempotencyRecord;
import com.masrufi.framework.application.murabaha.IdempotencyStore;
import com.masrufi.framework.application.service.PaymentValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Shared durable idempotency service for financial operations (SEC-T39 / MSF-11).
 * Persists scoped idempotency receipts with configurable TTL, strict key validation,
 * and SHA-256 principal isolation so one caller can never read or replay another caller's key.
 */
@Service
public class FinancialIdempotencyService {

    public record IdempotencyRecordSummary(
        String operation,
        String idempotencyKey,
        String requestHash,
        int outcomeStatus,
        String payloadType,
        Instant createdAt,
        Instant expiresAt
    ) {}

    private final IdempotencyProperties properties;
    private final IdempotencyRepositoryPort durableRepository;
    private final Clock clock;
    private final IdempotencyStore store;
    private final Pattern keyPattern;

    @Autowired
    public FinancialIdempotencyService(
        ObjectProvider<IdempotencyProperties> propertiesProvider,
        ObjectProvider<IdempotencyRepositoryPort> durableRepositoryProvider,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider
    ) {
        this(
            propertiesProvider != null ? propertiesProvider.getIfAvailable(IdempotencyProperties::new) : new IdempotencyProperties(),
            durableRepositoryProvider != null ? durableRepositoryProvider.getIfAvailable() : null,
            objectMapper,
            clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC()
        );
    }

    public FinancialIdempotencyService(
        IdempotencyProperties properties,
        IdempotencyRepositoryPort durableRepository,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        if (this.properties.isRequireDurableStore() && durableRepository == null) {
            throw new IllegalStateException(
                "masrufi.idempotency.require-durable-store=true requires an IdempotencyRepositoryPort bean"
            );
        }
        this.durableRepository = durableRepository;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.keyPattern = Pattern.compile(this.properties.getKeyPattern());
        this.store = new IdempotencyStore(
            this.clock,
            this.properties.getTtlDuration(),
            this.durableRepository,
            objectMapper,
            this.properties.getMaxInMemoryEntries()
        );
    }

    @Transactional
    public <T> T executeFinancialOperation(
        String operation,
        String authenticatedPrincipal,
        String idempotencyKey,
        String requestFingerprint,
        Class<T> responseType,
        Supplier<T> action
    ) {
        return executeWithScopeIdentifier(
            operation,
            requireNonBlank(authenticatedPrincipal, "authenticatedPrincipal"),
            idempotencyKey,
            requestFingerprint,
            responseType,
            action
        );
    }

    /**
     * Executes an idempotent operation partitioned by a canonical shared resource identifier
     * (for servicer-restricted multi-actor endpoints that require cross-actor deduplication on the same resource).
     */
    @Transactional
    public <T> T executeResourceScopedOperation(
        String operation,
        String resourceId,
        String idempotencyKey,
        String requestFingerprint,
        Class<T> responseType,
        Supplier<T> action
    ) {
        return executeWithScopeIdentifier(
            operation,
            requireNonBlank(resourceId, "resourceId"),
            idempotencyKey,
            requestFingerprint,
            responseType,
            action
        );
    }

    private <T> T executeWithScopeIdentifier(
        String operation,
        String scopeIdentifier,
        String idempotencyKey,
        String requestFingerprint,
        Class<T> responseType,
        Supplier<T> action
    ) {
        String normalizedOperation = requireNonBlank(operation, "operation");
        String normalizedKey = validateIdempotencyKey(idempotencyKey);
        if (requestFingerprint == null || requestFingerprint.isBlank()) {
            throw new PaymentValidationException("requestFingerprint must not be blank.");
        }
        Objects.requireNonNull(responseType, "responseType must not be null");
        Objects.requireNonNull(action, "action must not be null");

        String scope = scopeFor(normalizedOperation, scopeIdentifier);
        return store.executeScoped(scope, normalizedKey, requestFingerprint, responseType, action);
    }

    @Transactional(readOnly = true)
    public Optional<IdempotencyRecordSummary> lookupRecord(
        String operation,
        String authenticatedPrincipal,
        String idempotencyKey
    ) {
        if (durableRepository == null) {
            return Optional.empty();
        }
        String normalizedOperation = requireNonBlank(operation, "operation");
        String normalizedPrincipal = requireNonBlank(authenticatedPrincipal, "authenticatedPrincipal");
        String normalizedKey = validateIdempotencyKey(idempotencyKey);
        String scope = scopeFor(normalizedOperation, normalizedPrincipal);

        Optional<DurableIdempotencyRecord> found = durableRepository.findByScopeAndKey(scope, normalizedKey);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        DurableIdempotencyRecord record = found.get();
        if (!clock.instant().isBefore(record.expiresAt())) {
            return Optional.empty();
        }
        return Optional.of(new IdempotencyRecordSummary(
            normalizedOperation,
            record.idempotencyKey(),
            record.requestHash(),
            record.outcomeStatus(),
            record.payloadType(),
            record.createdAt(),
            record.expiresAt()
        ));
    }

    public String validateIdempotencyKey(String idempotencyKey) {
        String normalized = requireNonBlank(idempotencyKey, "X-Idempotency-Key");
        if (normalized.length() > properties.getMaxKeyLength()) {
            throw new PaymentValidationException(
                "X-Idempotency-Key exceeds maximum length of " + properties.getMaxKeyLength() + "."
            );
        }
        for (int i = 0; i < normalized.length(); i++) {
            if (Character.isISOControl(normalized.charAt(i))) {
                throw new PaymentValidationException("X-Idempotency-Key contains invalid control characters.");
            }
        }
        if (!keyPattern.matcher(normalized).matches()) {
            throw new PaymentValidationException("X-Idempotency-Key contains disallowed characters.");
        }
        return normalized;
    }

    public static String scopeFor(String operation, String authenticatedPrincipal) {
        String normalizedOperation = requireNonBlank(operation, "operation");
        String normalizedPrincipal = requireNonBlank(authenticatedPrincipal, "authenticatedPrincipal");
        return normalizedOperation + ":" + IdempotencyStore.fingerprint(normalizedPrincipal).substring(0, 32);
    }

    public static String fingerprint(String raw) {
        return IdempotencyStore.fingerprint(raw);
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new PaymentValidationException(fieldName + " must not be blank.");
        }
        return value.trim();
    }
}
