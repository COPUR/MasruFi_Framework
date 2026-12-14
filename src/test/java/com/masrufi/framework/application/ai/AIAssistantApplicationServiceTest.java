package com.masrufi.framework.application.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.ai.AiAssistantDtos.ComprehensiveLoanAnalysisRequest;
import com.masrufi.framework.api.ai.AiAssistantDtos.ComprehensiveLoanAnalysisResult;
import com.masrufi.framework.api.ai.AiAssistantDtos.CustomerFinancialProfile;
import com.masrufi.framework.api.ai.AiAssistantDtos.LoanRequestProfile;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;

class AIAssistantApplicationServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-05T12:00:00Z");

    @Test
    void scoresApprovalsReviewsAndShariaRejectionsWithIdempotencyAuditAndBolaChecks() {
        InMemoryIdempotencyRepo idempotencyRepo = new InMemoryIdempotencyRepo();
        RecordingOutbox outbox = new RecordingOutbox();
        AIAssistantApplicationService service = new AIAssistantApplicationService(
            idempotencyRepo,
            outbox,
            new ObjectMapper().findAndRegisterModules(),
            Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );

        ComprehensiveLoanAnalysisRequest lowRisk = new ComprehensiveLoanAnalysisRequest(
            "LOAN-2026-001",
            "COMPREHENSIVE",
            true,
            true,
            true,
            new CustomerFinancialProfile(760, new BigDecimal("120000.00"), new BigDecimal("0.30"), 36, "OWN"),
            new LoanRequestProfile(new BigDecimal("50000.00"), "HOME_EQUIPMENT", 24, new BigDecimal("4.50"))
        );

        assertThrows(IllegalArgumentException.class, () ->
            service.analyzeLoanApplication("  ", "fapi-1", null, "officer-1", "10.0.0.1", lowRisk));

        ComprehensiveLoanAnalysisResult first = service.analyzeLoanApplication(
            "idem-ai-1", "fapi-1", null, "officer-1", "10.0.0.1", lowRisk
        );
        assertEquals("APPROVE", first.overallRecommendation());
        assertEquals("LOW", first.riskAssessment().riskScore());
        assertEquals("PASS", first.complianceCheck().shariaCompliance());
        assertEquals(2, outbox.events.size());
        assertEquals(AIAssistantApplicationService.EVENT_ANALYSIS_COMPLETED, outbox.events.get(0).ceType());
        assertEquals(AIAssistantApplicationService.EVENT_AI_AUDIT, outbox.events.get(1).ceType());

        // Idempotent replay returns identical analysisId with zero extra outbox events
        ComprehensiveLoanAnalysisResult replay = service.analyzeLoanApplication(
            "idem-ai-1", "fapi-2", null, "officer-1", "10.0.0.1", lowRisk
        );
        assertEquals(first.analysisId(), replay.analysisId());
        assertEquals(2, outbox.events.size());

        // Different payload with same idempotency key -> IdempotencyConflictException
        ComprehensiveLoanAnalysisRequest modified = new ComprehensiveLoanAnalysisRequest(
            "LOAN-2026-001",
            "COMPREHENSIVE",
            true,
            true,
            true,
            new CustomerFinancialProfile(610, new BigDecimal("40000.00"), new BigDecimal("0.55"), 6, "RENT"),
            new LoanRequestProfile(new BigDecimal("250000.00"), "HOME_EQUIPMENT", 60, new BigDecimal("4.50"))
        );
        assertThrows(IdempotencyConflictException.class, () ->
            service.analyzeLoanApplication("idem-ai-1", "fapi-3", null, "officer-1", null, modified));

        // Elevated risk + fraud alert -> REVIEW
        ComprehensiveLoanAnalysisResult review = service.analyzeLoanApplication(
            "idem-ai-2", "fapi-4", null, "officer-1", null, modified
        );
        assertEquals("REVIEW", review.overallRecommendation());
        assertEquals("HIGH", review.riskAssessment().riskScore());
        assertEquals("ELEVATED", review.fraudDetection().fraudRisk());

        // Prohibited purpose -> REJECT, optional sections disabled
        ComprehensiveLoanAnalysisRequest prohibited = new ComprehensiveLoanAnalysisRequest(
            "LOAN-2026-002",
            "SHARIA_CHECK",
            false,
            false,
            true,
            new CustomerFinancialProfile(780, new BigDecimal("150000.00"), new BigDecimal("0.20"), 48, "OWN"),
            new LoanRequestProfile(new BigDecimal("20000.00"), "ALCOHOL_INVENTORY", 12, new BigDecimal("0.00"))
        );
        ComprehensiveLoanAnalysisResult rejected = service.analyzeLoanApplication(
            "idem-ai-3", "fapi-5", null, "officer-1", null, prohibited
        );
        assertEquals("REJECT", rejected.overallRecommendation());
        assertEquals("REJECTED", rejected.complianceCheck().shariaCompliance());
        assertNull(rejected.riskAssessment());
        assertNull(rejected.fraudDetection());

        // BOLA + missing lookup
        assertEquals(first.analysisId(), service.getAnalysis(first.analysisId(), "officer-1", false).analysisId());
        assertEquals(first.analysisId(), service.getAnalysis(first.analysisId(), "auditor-1", true).analysisId());
        assertThrows(MandateViolationException.class, () ->
            service.getAnalysis(first.analysisId(), "officer-99", false));
        assertThrows(AiAnalysisNotFoundException.class, () ->
            service.getAnalysis("AI-MISSING", "officer-1", false));
        assertTrue(outbox.findByCaseId("LOAN-2026-001").size() >= 2);
    }

    private static final class InMemoryIdempotencyRepo implements IdempotencyRepositoryPort {
        private final Map<String, DurableIdempotencyRecord> map = new ConcurrentHashMap<>();

        @Override
        public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey) {
            return Optional.ofNullable(map.get(DurableIdempotencyRecord.buildRecordId(scope, idempotencyKey)));
        }

        @Override
        public DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord record) {
            map.put(record.recordId(), record);
            return record;
        }

        @Override
        public void deleteAndFlush(String recordId) {
            map.remove(recordId);
        }
    }

    private static final class RecordingOutbox implements OutboxPublishPort {
        private final List<MurabahaOutboxEvent> events = new ArrayList<>();

        @Override
        public PublishConfirmation publish(MurabahaOutboxEvent event) {
            events.add(event.withConfirmedAt(FIXED_NOW));
            return new PublishConfirmation(event.ceId(), FIXED_NOW);
        }

        @Override
        public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
            return events.stream().filter(e -> caseId.equals(e.partitionKey())).toList();
        }

        @Override
        public List<MurabahaOutboxEvent> findAll() {
            return List.copyOf(events);
        }

        @Override
        public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
            return List.of();
        }
    }
}
