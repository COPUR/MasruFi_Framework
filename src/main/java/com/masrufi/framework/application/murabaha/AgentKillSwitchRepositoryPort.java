package com.masrufi.framework.application.murabaha;

import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import java.util.Optional;

public interface AgentKillSwitchRepositoryPort {

    Optional<AgentKillSwitch> findByAgentId(String agentId);

    Optional<AgentKillSwitch> findByAgentIdForUpdate(String agentId);

    boolean isEngaged(String agentId);

    AgentKillSwitch save(AgentKillSwitch killSwitch);
}
