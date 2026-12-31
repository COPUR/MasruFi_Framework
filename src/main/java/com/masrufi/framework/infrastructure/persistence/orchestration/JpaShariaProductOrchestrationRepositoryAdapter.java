package com.masrufi.framework.infrastructure.persistence.orchestration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationRepositoryPort;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class JpaShariaProductOrchestrationRepositoryAdapter implements ShariaProductOrchestrationRepositoryPort {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

    private final ShariaProductOrchestrationSpringDataRepository repository;
    private final ObjectMapper objectMapper;

    public JpaShariaProductOrchestrationRepositoryAdapter(
        ShariaProductOrchestrationSpringDataRepository repository,
        ObjectMapper objectMapper
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public ShariaProductOrchestration save(ShariaProductOrchestration orchestration) {
        ShariaProductOrchestrationJpaEntity saved = repository.saveAndFlush(toEntity(orchestration));
        orchestration.markPersisted(saved.getVersion());
        return toDomain(saved);
    }

    @Override
    public Optional<ShariaProductOrchestration> findById(String orchestrationId) {
        return repository.findById(orchestrationId).map(this::toDomain);
    }

    @Override
    public Optional<ShariaProductOrchestration> findByIdForUpdate(String orchestrationId) {
        return repository.findByOrchestrationIdForUpdate(orchestrationId).map(this::toDomain);
    }

    @Override
    public List<ShariaProductOrchestration> findByCustomerId(String customerId) {
        return repository.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
            .map(this::toDomain)
            .toList();
    }

    private ShariaProductOrchestrationJpaEntity toEntity(ShariaProductOrchestration d) {
        return new ShariaProductOrchestrationJpaEntity(
            d.getOrchestrationId(),
            d.getContractType(),
            d.getShariaStandard(),
            d.getCustomerId(),
            d.getMandateId(),
            d.getAssetCategory(),
            d.getAssetDescription(),
            d.getPrincipalMinor(),
            d.getProfitOrRentalMinor(),
            d.getTotalObligationMinor(),
            d.getCurrency(),
            d.getShariaRuleVersion(),
            d.getStatus(),
            writeNotes(d.getComplianceNotes()),
            d.getCreatedAt(),
            d.getUpdatedAt(),
            d.getBookedAt(),
            d.getSettledAt(),
            d.getReversedAt(),
            d.getReversalReason(),
            d.getVersion(),
            d.isNewEntity()
        );
    }

    private ShariaProductOrchestration toDomain(ShariaProductOrchestrationJpaEntity e) {
        return ShariaProductOrchestration.rehydrate(
            e.getOrchestrationId(),
            e.getContractType(),
            e.getShariaStandard(),
            e.getCustomerId(),
            e.getMandateId(),
            e.getAssetCategory(),
            e.getAssetDescription(),
            e.getPrincipalMinor(),
            e.getProfitOrRentalMinor(),
            e.getCurrency(),
            e.getShariaRuleVersion(),
            e.getStatus(),
            readNotes(e.getComplianceNotesJson()),
            e.getCreatedAt(),
            e.getUpdatedAt(),
            e.getBookedAt(),
            e.getSettledAt(),
            e.getReversedAt(),
            e.getReversalReason(),
            e.getVersion()
        );
    }

    private String writeNotes(List<String> notes) {
        try {
            return objectMapper.writeValueAsString(notes == null ? List.of() : notes);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize compliance notes", ex);
        }
    }

    private List<String> readNotes(String json) {
        try {
            return objectMapper.readValue(json, STRING_LIST);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize compliance notes", ex);
        }
    }
}
