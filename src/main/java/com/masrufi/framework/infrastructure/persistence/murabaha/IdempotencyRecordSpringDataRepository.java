package com.masrufi.framework.infrastructure.persistence.murabaha;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdempotencyRecordSpringDataRepository extends JpaRepository<IdempotencyRecordJpaEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from IdempotencyRecordJpaEntity r where r.scope = :scope and r.idempotencyKey = :idempotencyKey")
    Optional<IdempotencyRecordJpaEntity> findByScopeAndKeyForUpdate(
        @Param("scope") String scope,
        @Param("idempotencyKey") String idempotencyKey
    );

    Optional<IdempotencyRecordJpaEntity> findByScopeAndIdempotencyKey(String scope, String idempotencyKey);
}
