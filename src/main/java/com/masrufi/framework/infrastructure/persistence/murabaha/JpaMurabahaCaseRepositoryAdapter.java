package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaInstallment;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class JpaMurabahaCaseRepositoryAdapter implements MurabahaCaseRepositoryPort {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final TypeReference<List<MurabahaInstallment>> INSTALLMENT_LIST = new TypeReference<>() {};

    private final MurabahaCaseSpringDataRepository repository;
    private final ObjectMapper objectMapper;

    public JpaMurabahaCaseRepositoryAdapter(
        MurabahaCaseSpringDataRepository repository,
        ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Override
    public MurabahaFinancingCase save(MurabahaFinancingCase c) {
        boolean isNew = c.isNewEntity();
        MurabahaFinancingCaseJpaEntity entity = new MurabahaFinancingCaseJpaEntity(
            c.getCaseId(),
            c.getMandateId(),
            c.getCustomerId(),
            c.getAssetCategory(),
            c.getAssetDescription(),
            c.getSupplierRef(),
            c.getCostPriceMinor(),
            c.getMarkupMinor(),
            c.getTotalSaleMinor(),
            c.getCurrency(),
            c.getInstallmentCount(),
            c.getShariaRuleVersion(),
            c.getStatus(),
            toJson(c.getScreeningNotes()),
            c.getAssetAcquisitionRef(),
            c.getHumanSignerId(),
            c.getSignatureReference(),
            c.getSignedAt(),
            c.isHumanSignatureRecorded(),
            toJson(c.getInstallments()),
            c.getSettledAt(),
            c.getSettlementAmountMinor(),
            c.getSettlementPenaltyMinor(),
            c.isEarlySettlement(),
            c.getMarkupAmendedAt(),
            c.getMarkupAmendmentCount(),
            c.isFinancierAssetOwned(),
            c.getAssetOwnershipRecordedAt(),
            c.getAssetOwnershipEvidenceRef(),
            c.getVersion(),
            isNew
        );
        MurabahaFinancingCase saved = toDomain(repository.saveAndFlush(entity));
        c.markPersisted();
        return saved;
    }

    @Override
    public Optional<MurabahaFinancingCase> findById(String caseId) {
        return repository.findById(caseId).map(this::toDomain);
    }

    @Override
    public Optional<MurabahaFinancingCase> findByIdForUpdate(String caseId) {
        return repository.findByIdForUpdate(caseId).map(this::toDomain);
    }

    @Override
    public List<MurabahaFinancingCase> findByMandateIdForUpdate(String mandateId) {
        return repository.findByMandateIdForUpdate(mandateId).stream()
            .map(this::toDomain)
            .toList();
    }

    private MurabahaFinancingCase toDomain(MurabahaFinancingCaseJpaEntity e) {
        return MurabahaFinancingCase.rehydrate(
            e.getCaseId(),
            e.getMandateId(),
            e.getCustomerId(),
            e.getAssetCategory(),
            e.getAssetDescription(),
            e.getSupplierRef(),
            e.getCostPriceMinor(),
            e.getMarkupMinor(),
            e.getCurrency(),
            e.getInstallmentCount(),
            e.getShariaRuleVersion(),
            e.getStatus(),
            readJson(e.getScreeningNotesJson(), STRING_LIST),
            e.getAssetAcquisitionRef(),
            e.getHumanSignerId(),
            e.getSignatureReference(),
            e.getSignedAt(),
            e.isHumanSignatureRecorded(),
            readJson(e.getInstallmentsJson(), INSTALLMENT_LIST),
            e.getSettledAt(),
            e.getSettlementAmountMinor(),
            e.getSettlementPenaltyMinor(),
            e.isEarlySettlement(),
            e.getMarkupAmendedAt(),
            e.getMarkupAmendmentCount(),
            e.isFinancierAssetOwned(),
            e.getAssetOwnershipRecordedAt(),
            e.getAssetOwnershipEvidenceRef(),
            e.getVersion()
        );
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize Murabaha case field", ex);
        }
    }

    private <T> T readJson(String json, TypeReference<T> ref) {
        try {
            return objectMapper.readValue(json, ref);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize Murabaha case field", ex);
        }
    }
}
