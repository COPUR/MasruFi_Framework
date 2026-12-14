package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class JpaIdempotencyRepositoryAdapter implements IdempotencyRepositoryPort {

    private final IdempotencyRecordSpringDataRepository repository;

    public JpaIdempotencyRepositoryAdapter(IdempotencyRecordSpringDataRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey) {
        return repository.findByScopeAndKeyForUpdate(scope, idempotencyKey).map(this::toRecord);
    }

    @Override
    public Optional<DurableIdempotencyRecord> findByScopeAndKey(String scope, String idempotencyKey) {
        return repository.findByScopeAndIdempotencyKey(scope, idempotencyKey).map(this::toRecord);
    }

    @Override
    public DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord r) {
        IdempotencyRecordJpaEntity saved = repository.saveAndFlush(new IdempotencyRecordJpaEntity(
            r.recordId(),
            r.scope(),
            r.idempotencyKey(),
            r.requestHash(),
            r.outcomeStatus(),
            r.payloadType(),
            r.payloadJson(),
            r.createdAt(),
            r.expiresAt(),
            true
        ));
        return toRecord(saved);
    }

    @Override
    public void deleteAndFlush(String recordId) {
        repository.deleteById(recordId);
        repository.flush();
    }

    private DurableIdempotencyRecord toRecord(IdempotencyRecordJpaEntity e) {
        return new DurableIdempotencyRecord(
            e.getRecordId(),
            e.getScope(),
            e.getIdempotencyKey(),
            e.getRequestHash(),
            e.getOutcomeStatus(),
            e.getPayloadType(),
            e.getPayloadJson(),
            e.getCreatedAt(),
            e.getExpiresAt()
        );
    }
}
