package com.masrufi.framework.infrastructure.persistence.murabaha;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AgentMandateSpringDataRepository extends JpaRepository<AgentMandateJpaEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from AgentMandateJpaEntity m where m.mandateId = :mandateId")
    Optional<AgentMandateJpaEntity> findByIdForUpdate(@Param("mandateId") String mandateId);

    @Query("select m.mandateId from AgentMandateJpaEntity m where m.agentId = :agentId")
    List<String> findMandateIdsByAgentId(@Param("agentId") String agentId);
}
