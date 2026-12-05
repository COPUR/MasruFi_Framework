package com.masrufi.framework.application.murabaha;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaInstallment;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Jackson snapshot mapper keeping pure domain aggregates free of serialization annotations.
 */
public final class MurabahaDomainSnapshots {

    private MurabahaDomainSnapshots() {}

    public record MandateSnapshot(
        String mandateId,
        String agentId,
        String customerId,
        Set<String> scopes,
        long maxFinancingMinor,
        long dailyAggregateCapMinor,
        long consumedDailyMinor,
        LocalDate lastUsageDate,
        String currency,
        Set<String> allowedAssetCategories,
        Instant expiresAt,
        boolean revoked,
        long version
    ) {
        public static MandateSnapshot from(AgentMandate m) {
            return new MandateSnapshot(
                m.getMandateId(),
                m.getAgentId(),
                m.getCustomerId(),
                m.getScopes(),
                m.getMaxFinancingMinor(),
                m.getDailyAggregateCapMinor(),
                m.getConsumedDailyMinor(),
                m.getLastUsageDate(),
                m.getCurrency(),
                m.getAllowedAssetCategories(),
                m.getExpiresAt(),
                m.isRevoked(),
                m.getVersion()
            );
        }

        public AgentMandate toDomain() {
            return AgentMandate.rehydrate(
                mandateId,
                agentId,
                customerId,
                scopes,
                maxFinancingMinor,
                dailyAggregateCapMinor,
                consumedDailyMinor,
                lastUsageDate,
                currency,
                allowedAssetCategories,
                expiresAt,
                revoked,
                version
            );
        }
    }

    public record CaseSnapshot(
        String caseId,
        String mandateId,
        String customerId,
        String assetCategory,
        String assetDescription,
        String supplierRef,
        long costPriceMinor,
        long markupMinor,
        String currency,
        int installmentCount,
        String shariaRuleVersion,
        MurabahaCaseStatus status,
        List<String> screeningNotes,
        String assetAcquisitionRef,
        String humanSignerId,
        String signatureReference,
        Instant signedAt,
        boolean humanSignatureRecorded,
        List<MurabahaInstallment> installments,
        long version
    ) {
        public static CaseSnapshot from(MurabahaFinancingCase c) {
            return new CaseSnapshot(
                c.getCaseId(),
                c.getMandateId(),
                c.getCustomerId(),
                c.getAssetCategory(),
                c.getAssetDescription(),
                c.getSupplierRef(),
                c.getCostPriceMinor(),
                c.getMarkupMinor(),
                c.getCurrency(),
                c.getInstallmentCount(),
                c.getShariaRuleVersion(),
                c.getStatus(),
                c.getScreeningNotes(),
                c.getAssetAcquisitionRef(),
                c.getHumanSignerId(),
                c.getSignatureReference(),
                c.getSignedAt(),
                c.isHumanSignatureRecorded(),
                c.getInstallments(),
                c.getVersion()
            );
        }

        public MurabahaFinancingCase toDomain() {
            return MurabahaFinancingCase.rehydrate(
                caseId,
                mandateId,
                customerId,
                assetCategory,
                assetDescription,
                supplierRef,
                costPriceMinor,
                markupMinor,
                currency,
                installmentCount,
                shariaRuleVersion,
                status,
                screeningNotes,
                assetAcquisitionRef,
                humanSignerId,
                signatureReference,
                signedAt,
                humanSignatureRecorded,
                installments,
                version
            );
        }
    }

    public static String serializeDomainObject(Object value, ObjectMapper mapper) {
        try {
            if (value instanceof AgentMandate mandate) {
                return mapper.writeValueAsString(MandateSnapshot.from(mandate));
            }
            if (value instanceof MurabahaFinancingCase financingCase) {
                return mapper.writeValueAsString(CaseSnapshot.from(financingCase));
            }
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize idempotency response", ex);
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> T deserializeDomainObject(String json, Class<T> targetType, ObjectMapper mapper) {
        try {
            if (AgentMandate.class.equals(targetType)) {
                return (T) mapper.readValue(json, MandateSnapshot.class).toDomain();
            }
            if (MurabahaFinancingCase.class.equals(targetType)) {
                return (T) mapper.readValue(json, CaseSnapshot.class).toDomain();
            }
            return mapper.readValue(json, targetType);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize idempotency response", ex);
        }
    }
}
