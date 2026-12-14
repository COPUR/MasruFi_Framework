package com.masrufi.framework.infrastructure.persistence.murabaha;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentKillSwitchSpringDataRepository extends JpaRepository<AgentKillSwitchJpaEntity, String> {

    boolean existsByAgentIdAndEngagedTrue(String agentId);
}
