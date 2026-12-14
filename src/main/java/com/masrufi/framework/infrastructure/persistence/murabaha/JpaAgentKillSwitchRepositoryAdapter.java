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
    public boolean isEngaged(String agentId) {
        return repository.existsByAgentIdAndEngagedTrue(agentId);
    }

    @Override
    public Optional<AgentKillSwitch> findByAgentId(String agentId) {
        return repository.findById(agentId).map(this::toDomain);
    }

    @Override
    public AgentKillSwitch save(AgentKillSwitch killSwitch) {
        AgentKillSwitchJpaEntity entity = repository.findById(killSwitch.agentId())
            .map(existing -> {
                existing.applyState(
                    killSwitch.engaged(),
                    killSwitch.reason(),
                    killSwitch.updatedBy(),
                    killSwitch.updatedAt(),
                    killSwitch.engagedAt(),
                    killSwitch.releasedAt()
                );
                return existing;
            })
            .orElseGet(() -> new AgentKillSwitchJpaEntity(
                killSwitch.agentId(),
                killSwitch.engaged(),
                killSwitch.reason(),
                killSwitch.updatedBy(),
                killSwitch.updatedAt(),
                killSwitch.engagedAt(),
                killSwitch.releasedAt()
            ));
        return toDomain(repository.saveAndFlush(entity));
    }

    private AgentKillSwitch toDomain(AgentKillSwitchJpaEntity e) {
        return new AgentKillSwitch(
            e.getAgentId(),
            e.isEngaged(),
            e.getReason(),
            e.getUpdatedBy(),
            e.getUpdatedAt(),
            e.getEngagedAt(),
            e.getReleasedAt(),
            e.getVersion()
        );
    }
}
