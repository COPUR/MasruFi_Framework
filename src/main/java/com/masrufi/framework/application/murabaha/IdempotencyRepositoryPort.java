package com.masrufi.framework.application.murabaha;

import java.time.Instant;
import java.util.Optional;

public interface IdempotencyRepositoryPort {

    record DurableIdempotencyRecord(
        String recordId,
        String scope,
        String idempotencyKey,
        String requestHash,
        int outcomeStatus,
        String payloadType,
        String payloadJson,
        Instant createdAt,
        Instant expiresAt
    ) {
        public static String buildRecordId(String scope, String idempotencyKey) {
            return scope + ":" + idempotencyKey;
        }
    }

    Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey);

    default Optional<DurableIdempotencyRecord> findByScopeAndKey(String scope, String idempotencyKey) {
        return findByScopeAndKeyForUpdate(scope, idempotencyKey);
    }

    DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord record);

    void deleteAndFlush(String recordId);
}
