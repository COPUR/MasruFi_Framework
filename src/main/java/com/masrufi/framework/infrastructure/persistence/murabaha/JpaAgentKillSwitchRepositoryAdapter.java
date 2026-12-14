package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.application.murabaha.AgentKillSwitchRepositoryPort;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class JpaAgentKillSwitchRepositoryAdapter implements AgentKillSwitchRepositoryPort {

    private final AgentKillSwitchSpringDataRepository repository;

    public JpaAgentKillSwitchRepositoryAdapter(AgentKillSwitchSpringDataRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<AgentKillSwitch> findByAgentId(String agentId) {
        return repository.findById(agentId).map(this::toDomain);
    }

    @Override
    public Optional<AgentKillSwitch> findByAgentIdForUpdate(String agentId) {
        return repository.findByAgentIdForUpdate(agentId).map(this::toDomain);
    }

    @Override
    public boolean isEngaged(String agentId) {
        return repository.existsByAgentIdAndEngagedTrue(agentId);
    }

    @Override
    public AgentKillSwitch save(AgentKillSwitch killSwitch) {
        boolean isNew = !repository.existsById(killSwitch.getAgentId());
        AgentKillSwitchJpaEntity entity = new AgentKillSwitchJpaEntity(
            killSwitch.getAgentId(),
            killSwitch.isEngaged(),
            killSwitch.getReason(),
            killSwitch.getEngagedBy(),
            killSwitch.getEngagedAt(),
            killSwitch.getReleasedBy(),
            killSwitch.getReleasedAt(),
            killSwitch.getVersion(),
            isNew
        );
        return toDomain(repository.saveAndFlush(entity));
    }

    private AgentKillSwitch toDomain(AgentKillSwitchJpaEntity entity) {
        return AgentKillSwitch.rehydrate(
            entity.getAgentId(),
            entity.isEngaged(),
            entity.getReason(),
            entity.getEngagedBy(),
            entity.getEngagedAt(),
            entity.getReleasedBy(),
            entity.getReleasedAt(),
            entity.getVersion()
        );
    }
}
