package com.masrufi.framework.application.murabaha;

import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import java.util.Optional;

/**
 * Persistence port for per-agent Murabaha emergency kill-switch state.
 */
public interface AgentKillSwitchRepositoryPort {

    boolean isEngaged(String agentId);

    Optional<AgentKillSwitch> findByAgentId(String agentId);

    AgentKillSwitch save(AgentKillSwitch killSwitch);
}
