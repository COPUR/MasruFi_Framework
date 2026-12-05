package com.masrufi.framework.application.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.masrufi.framework.api.loan.LoanDtos.CreateLoanRequest;
import com.masrufi.framework.api.loan.LoanDtos.LoanAssetDto;
import com.masrufi.framework.api.loan.LoanDtos.LoanSummaryResponse;
import com.masrufi.framework.api.loan.LoanDtos.ProcessLoanPaymentRequest;
import com.masrufi.framework.application.loan.LoanOrchestrationService;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.service.UnauthorizedLoanAccessException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class AuditServiceIntegrationTest {

    @Autowired
    private AuditService auditService;

    @Autowired
    private SecurityAuditLogRepositoryPort auditLogRepository;

    @Autowired
    private LoanOrchestrationService loanOrchestrationService;

    @Autowired
    private OutboxPublishPort outboxPublisher;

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
    }
}
