package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Repository;

@Repository
public class JpaAgentMandateRepositoryAdapter implements AgentMandateRepositoryPort {

    private static final TypeReference<Set<String>> STRING_SET = new TypeReference<>() {};

    private final AgentMandateSpringDataRepository repository;
    private final ObjectMapper objectMapper;

    public JpaAgentMandateRepositoryAdapter(
        AgentMandateSpringDataRepository repository,
        ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Override
    public AgentMandate save(AgentMandate mandate) {
        boolean isNew = mandate.isNewEntity();
        AgentMandateJpaEntity entity = new AgentMandateJpaEntity(
            mandate.getMandateId(),
            mandate.getAgentId(),
            mandate.getCustomerId(),
            toJson(mandate.getScopes()),
            mandate.getMaxFinancingMinor(),
            mandate.getDailyAggregateCapMinor(),
            mandate.getConsumedDailyMinor(),
            mandate.getLastUsageDate(),
            mandate.getCurrency(),
            toJson(mandate.getAllowedAssetCategories()),
            mandate.getExpiresAt(),
            mandate.isRevoked(),
            mandate.getVersion(),
            isNew
        );
        AgentMandate saved = toDomain(repository.saveAndFlush(entity));
        mandate.markPersisted();
        return saved;
    }

    @Override
    public Optional<AgentMandate> findById(String mandateId) {
        return repository.findById(mandateId).map(this::toDomain);
    }

    @Override
    public Optional<AgentMandate> findByIdForUpdate(String mandateId) {
        return repository.findByIdForUpdate(mandateId).map(this::toDomain);
    }

    @Override
    public List<String> findMandateIdsByAgentId(String agentId) {
        return repository.findMandateIdsByAgentId(agentId);
    }

    private AgentMandate toDomain(AgentMandateJpaEntity e) {
        return AgentMandate.rehydrate(
            e.getMandateId(),
            e.getAgentId(),
            e.getCustomerId(),
            fromJson(e.getScopesJson()),
            e.getMaxFinancingMinor(),
            e.getDailyAggregateCapMinor(),
            e.getConsumedDailyMinor(),
            e.getLastUsageDate(),
            e.getCurrency(),
            fromJson(e.getAllowedAssetCategoriesJson()),
            e.getExpiresAt(),
            e.isRevoked(),
            e.getVersion()
        );
    }

    private String toJson(Set<String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize mandate string set", ex);
        }
    }

    private Set<String> fromJson(String json) {
        try {
            return objectMapper.readValue(json, STRING_SET);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize mandate string set", ex);
        }
    }
}
