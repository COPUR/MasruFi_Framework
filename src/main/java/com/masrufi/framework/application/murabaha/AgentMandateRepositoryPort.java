package com.masrufi.framework.application.murabaha;

import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import java.util.List;
import java.util.Optional;

public interface AgentMandateRepositoryPort {

    AgentMandate save(AgentMandate mandate);

    Optional<AgentMandate> findById(String mandateId);

    Optional<AgentMandate> findByIdForUpdate(String mandateId);

    List<String> findMandateIdsByAgentId(String agentId);
}
