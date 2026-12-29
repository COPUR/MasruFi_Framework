package com.masrufi.framework.infrastructure.persistence.murabaha;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssetOwnershipReceiptSpringDataRepository extends JpaRepository<AssetOwnershipReceiptJpaEntity, String> {
    Optional<AssetOwnershipReceiptJpaEntity> findByCaseId(String caseId);
}
