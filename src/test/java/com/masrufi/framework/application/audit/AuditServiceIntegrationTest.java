package com.masrufi.framework.application.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.masrufi.framework.api.ai.AiAssistantDtos.ComprehensiveLoanAnalysisRequest;
import com.masrufi.framework.api.ai.AiAssistantDtos.ComprehensiveLoanAnalysisResult;
import com.masrufi.framework.api.ai.AiAssistantDtos.CustomerFinancialProfile;
import com.masrufi.framework.api.ai.AiAssistantDtos.LoanRequestProfile;
import com.masrufi.framework.api.loan.LoanDtos.CreateLoanRequest;
import com.masrufi.framework.api.loan.LoanDtos.LoanAssetDto;
import com.masrufi.framework.api.loan.LoanDtos.LoanSummaryResponse;
import com.masrufi.framework.api.loan.LoanDtos.ProcessLoanPaymentRequest;
import com.masrufi.framework.application.ai.AIAssistantApplicationService;
import com.masrufi.framework.application.loan.LoanOrchestrationService;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.service.UnauthorizedLoanAccessException;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class AuditServiceIntegrationTest {

    @Autowired
    private AuditService auditService;

    @Autowired
    private SecurityAuditLogRepositoryPort auditLogRepository;

    @Autowired
    private LoanOrchestrationService loanOrchestrationService;

    @Autowired
    private AIAssistantApplicationService aiAssistantService;

    @Autowired
    private OutboxPublishPort outboxPublisher;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void persistsAuditRecordsAcrossFlywaySchemaIndexedQueriesAndUnifiedServices() {
        String actorId = "audit-officer-" + UUID.randomUUID().toString().substring(0, 8);
        String fapiId = UUID.randomUUID().toString();
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String rawIp = "203.0.113.199";

        LoanSummaryResponse created = loanOrchestrationService.createLoan(
            "audit-idem-" + UUID.randomUUID(),
            fapiId,
            "Sat, 05 Dec 2026 14:00:00 GMT",
            rawIp,
            traceparent,
            actorId,
            new CreateLoanRequest(
                "lender-audit-1",
                "borrower-audit-1",
                new LoanAssetDto("EQUITY", "HLAL", new BigDecimal("5")),
                new BigDecimal("1000.00"),
                "USD",
                LocalDate.now().plusMonths(3),
                "Audit integration test"
            )
        );

        List<SecurityAuditLogRecord> actorRecords = auditLogRepository.findByActorId(actorId);
        assertEquals(1, actorRecords.size());
        SecurityAuditLogRecord persistedLoanAudit = actorRecords.get(0);
        assertEquals(created.loanId(), persistedLoanAudit.entityId());
        assertEquals("LOAN_CREATED", persistedLoanAudit.eventType());
        assertEquals(AuditService.OUTCOME_ALLOWED, persistedLoanAudit.outcome());
        assertEquals(traceparent, persistedLoanAudit.traceparent());
        assertTrue(persistedLoanAudit.ipPresent());
        assertEquals(AuditService.hashIp(rawIp), persistedLoanAudit.ipFingerprint());
        assertFalse(persistedLoanAudit.metadataJson().contains(rawIp));

        // Direct AuditService violation + data access persistence
        String violationType = "TOKEN_BINDING_MISMATCH_" + UUID.randomUUID().toString().substring(0, 6);
        auditService.logSecurityViolation(
            violationType,
            "DPoP jkt thumbprint mismatch\nattempt",
            actorId,
            rawIp,
            fapiId
        );
        List<SecurityAuditLogRecord> byType = auditLogRepository.findByEventType(violationType);
        assertEquals(1, byType.size());
        assertEquals(AuditService.OUTCOME_DENIED, byType.get(0).outcome());
        assertFalse(byType.get(0).detailSummary().contains("\n"));

        auditService.logDataAccess("LOAN_PORTFOLIO_EXPORT", created.loanId(), actorId, rawIp, fapiId);
        List<SecurityAuditLogRecord> byEntity = auditLogRepository.findByEntityId(created.loanId());
        assertTrue(byEntity.size() >= 2);
        assertFalse(auditLogRepository.findAll().isEmpty());

        // BOLA failure on LoanOrchestrationService still persists audit record
        try {
            loanOrchestrationService.processRepayment(
                created.loanId(),
                "audit-bola-idem",
                fapiId,
                null,
                rawIp,
                traceparent,
                "attacker-audit-1",
                false,
                new ProcessLoanPaymentRequest("borrower-audit-1", new BigDecimal("100.00"), "USD", "REF-X")
            );
        } catch (UnauthorizedLoanAccessException ignored) {
            // expected
        }
        assertTrue(auditLogRepository.findByActorId("attacker-audit-1").stream()
            .anyMatch(r -> "LOAN_REPAYMENT_DENIED".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())));
        assertTrue(outboxPublisher.findByCaseId(violationType).stream()
            .anyMatch(e -> AuditService.EVENT_SECURITY_VIOLATION.equals(e.ceType())));

        // Allowed Loan reads + Loan GET BOLA refusal
        loanOrchestrationService.getLoan(
            created.loanId(),
            "borrower-audit-1",
            false,
            fapiId,
            null,
            rawIp,
            traceparent
        );
        assertTrue(auditLogRepository.findByActorId("borrower-audit-1").stream()
            .anyMatch(r -> "LOAN_ACCESSED".equals(r.eventType()) && created.loanId().equals(r.entityId())));

        // Loan GET BOLA refusal inside an outer rollback-only tx still commits via REQUIRES_NEW
        String loanReadAttacker = "loan-read-attacker-" + UUID.randomUUID().toString().substring(0, 6);
        transactionTemplate.executeWithoutResult(status -> {
            status.setRollbackOnly();
            try {
                loanOrchestrationService.getLoan(
                    created.loanId(),
                    loanReadAttacker,
                    false,
                    fapiId,
                    null,
                    rawIp,
                    traceparent
                );
            } catch (UnauthorizedLoanAccessException ignored) {
                // expected
            }
        });
        assertTrue(auditLogRepository.findByActorId(loanReadAttacker).stream()
            .anyMatch(r -> "LOAN_ACCESS_DENIED".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())));

        // Allowed AI read + AI GET BOLA refusal
        String aiOwner = "ai-owner-" + UUID.randomUUID().toString().substring(0, 6);
        ComprehensiveLoanAnalysisResult aiResult = aiAssistantService.analyzeLoanApplication(
            "ai-audit-idem-" + UUID.randomUUID(),
            fapiId,
            traceparent,
            aiOwner,
            rawIp,
            new ComprehensiveLoanAnalysisRequest(
                "LOAN-AI-AUDIT-1",
                "COMPREHENSIVE",
                true,
                true,
                true,
                new CustomerFinancialProfile(760, new BigDecimal("120000.00"), new BigDecimal("0.30"), 36, "OWN"),
                new LoanRequestProfile(new BigDecimal("40000.00"), "HOME_EQUIPMENT", 24, new BigDecimal("4.50"))
            )
        );
        aiAssistantService.getAnalysis(aiResult.analysisId(), aiOwner, false, fapiId, rawIp, traceparent);
        assertTrue(auditLogRepository.findByActorId(aiOwner).stream()
            .anyMatch(r -> "AI_ANALYSIS_READ".equals(r.eventType()) && aiResult.analysisId().equals(r.entityId())));

        String aiAttacker = "ai-attacker-" + UUID.randomUUID().toString().substring(0, 6);
        try {
            aiAssistantService.getAnalysis(aiResult.analysisId(), aiAttacker, false, fapiId, rawIp, traceparent);
        } catch (MandateViolationException ignored) {
            // expected
        }
        assertTrue(auditLogRepository.findByActorId(aiAttacker).stream()
            .anyMatch(r -> "AI_ACCESS_DENIED".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())));
        assertTrue(outboxPublisher.findByCaseId("AI_ACCESS_DENIED").stream()
            .anyMatch(e -> AuditService.EVENT_SECURITY_VIOLATION.equals(e.ceType())
                && e.payloadJson().contains(aiAttacker)));
    }
}
