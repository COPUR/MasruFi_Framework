package com.masrufi.framework.application.orchestration;

import com.masrufi.framework.domain.orchestration.ShariaProductOrchestration;
import java.util.List;
import java.util.Optional;

/**
 * Hexagonal persistence port for Sharia product orchestration Control Records.
 */
public interface ShariaProductOrchestrationRepositoryPort {

    ShariaProductOrchestration save(ShariaProductOrchestration orchestration);

    Optional<ShariaProductOrchestration> findById(String orchestrationId);

    Optional<ShariaProductOrchestration> findByIdForUpdate(String orchestrationId);

    List<ShariaProductOrchestration> findByCustomerId(String customerId);
}
