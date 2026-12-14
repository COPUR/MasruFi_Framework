package com.masrufi.framework.infrastructure.persistence.murabaha;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AgentKillSwitchSpringDataRepository extends JpaRepository<AgentKillSwitchJpaEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT k FROM AgentKillSwitchJpaEntity k WHERE k.agentId = :agentId")
    Optional<AgentKillSwitchJpaEntity> findByAgentIdForUpdate(@Param("agentId") String agentId);

    boolean existsByAgentIdAndEngagedTrue(String agentId);
}
