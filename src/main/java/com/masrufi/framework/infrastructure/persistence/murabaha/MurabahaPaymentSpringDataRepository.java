package com.masrufi.framework.infrastructure.persistence.murabaha;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MurabahaPaymentSpringDataRepository extends JpaRepository<MurabahaPaymentJpaEntity, String> {
}
