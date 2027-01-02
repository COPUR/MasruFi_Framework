package com.masrufi.framework.application.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.service.PaymentAllocation;
import com.masrufi.framework.application.service.PaymentReceipt;
import com.masrufi.framework.domain.common.Money;
import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-05T14:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    @Test
    void logsAllFourAuditOperationsWithHashedIpSanitizationAndCloudEventsOutbox() {
        InMemoryAuditRepo repo = new InMemoryAuditRepo();
        RecordingOutbox outbox = new RecordingOutbox();
        AuditService auditService = new AuditService(repo, outbox, new ObjectMapper(), FIXED_CLOCK);

        assertThrows(IllegalArgumentException.class, () ->
            auditService.logLoanCreation(null, "u1", "203.0.113.10", UUID.randomUUID().toString(), "curl/8.0"));
        assertThrows(IllegalArgumentException.class, () ->
            auditService.logPaymentProcessing(null, "u1", "203.0.113.10", UUID.randomUUID().toString(), "curl/8.0"));

        String fapiId = UUID.randomUUID().toString();
        String rawIp = "198.51.100.77";
        String expectedIpHash = AuditService.hashIp(rawIp);
        assertNull(AuditService.hashIp(null));
        assertNull(AuditService.hashIp("   "));

        QardHassanLoan loan = new QardHassanLoan(
            "lender-1",
            "borrower-1",
            new QardHassanLoan.Asset("EQUITY", "HLAL", new BigDecimal("10")),
            new Money(new BigDecimal("1500.00"), "USD"),
            LocalDate.of(2027, 6, 1),
            "Education"
        );
        auditService.logLoanCreation(loan, "loan-officer-1", rawIp, fapiId, "MasruFiClient/1.0\r\nInjectedHeader: bad");

        PaymentReceipt receipt = new PaymentReceipt(
            "pay-001",
            loan.getId(),
            "borrower-1",
            new Money(new BigDecimal("500.00"), "USD"),
            new PaymentAllocation(
                new Money(new BigDecimal("500.00"), "USD"),
                Money.ofZero("USD"),
                new Money(new BigDecimal("1000.00"), "USD")
            ),
            "idem-1",
            fapiId,
            "REF-1",
            PaymentReceipt.PaymentStatus.COMPLETED,
            FIXED_NOW
        );
        auditService.logPaymentProcessing(receipt, "borrower-1", rawIp, fapiId, "A".repeat(400));

        auditService.logSecurityViolation(
            "BOLA_DENIED\nFAKE_LOG",
            "Attempted spoof\r\nforged entry " + "X".repeat(600),
            "attacker-1",
            rawIp,
            fapiId
        );

        auditService.logDataAccess("LOAN_READ", loan.getId(), "sharia-auditor-1", null, fapiId);

        assertEquals(4, repo.records.size());
        assertEquals(4, outbox.events.size());

        SecurityAuditLogRecord loanAudit = repo.records.get(0);
        assertEquals("LOAN_CREATION", loanAudit.eventType());
        assertEquals(loan.getId(), loanAudit.entityId());
        assertEquals("loan-officer-1", loanAudit.actorId());
        assertEquals(AuditService.OUTCOME_ALLOWED, loanAudit.outcome());
        assertTrue(loanAudit.ipPresent());
        assertEquals(expectedIpHash, loanAudit.ipFingerprint());
        assertFalse(loanAudit.userAgent().contains("\r"));
        assertFalse(loanAudit.userAgent().contains("\n"));

        SecurityAuditLogRecord paymentAudit = repo.records.get(1);
        assertEquals("PAYMENT_PROCESSING", paymentAudit.eventType());
        assertEquals(256, paymentAudit.userAgent().length());

        SecurityAuditLogRecord violationAudit = repo.records.get(2);
        assertEquals(AuditService.OUTCOME_DENIED, violationAudit.outcome());
        assertFalse(violationAudit.eventType().contains("\n"));
        assertFalse(violationAudit.detailSummary().contains("\r"));
        assertEquals(512, violationAudit.detailSummary().length());
        assertEquals(AuditService.EVENT_SECURITY_VIOLATION, outbox.events.get(2).ceType());

        SecurityAuditLogRecord accessAudit = repo.records.get(3);
        assertEquals("LOAN_READ", accessAudit.eventType());
        assertFalse(accessAudit.ipPresent());
        assertNull(accessAudit.ipFingerprint());

        // Raw IP address must never leak into any persisted record or outbox event
        for (SecurityAuditLogRecord rec : repo.records) {
            assertFalse(rec.metadataJson().contains(rawIp));
            assertFalse(rec.detailSummary().contains(rawIp));
            assertNotNull(rec.traceparent());
            assertTrue(rec.traceparent().startsWith("00-"));
        }
        for (MurabahaOutboxEvent ev : outbox.events) {
            assertFalse(ev.payloadJson().contains(rawIp));
            assertEquals("1.0", ev.ceSpecVersion());
        }

        // Oversized metadata always produces valid JSON <= 4000 chars with _truncated marker
        Map<String, Object> oversizedMeta = new LinkedHashMap<>();
        for (int i = 0; i < 20; i++) {
            oversizedMeta.put("key" + i, "M".repeat(450));
        }
        SecurityAuditLogRecord truncatedRecord = auditService.recordUnifiedAudit(
            AuditService.EVENT_SECURITY_AUDIT,
            AuditService.DEFAULT_SOURCE,
            AuditService.DEFAULT_MANDATE_REF,
            "OVERFLOW_CHECK",
            "entity-overflow-1",
            "officer-1",
            rawIp,
            fapiId,
            "MasruFiClient/1.0",
            null,
            AuditService.OUTCOME_ALLOWED,
            "Oversized metadata test",
            oversizedMeta
        );
        assertTrue(truncatedRecord.metadataJson().length() <= 4000);
        JsonNode parsedOverflow = assertDoesNotThrowParse(truncatedRecord.metadataJson());
        assertTrue(parsedOverflow.path("metadata").path("_truncated").asBoolean(false));
        assertEquals("Oversized metadata test", parsedOverflow.path("detailSummary").asText());

        SecurityAuditLogRecord deniedJourneyAudit = auditService.recordDeniedJourneyAuditTrace(
            "VERIFY_PRE_SALE_ASSET_OWNERSHIP",
            "case-audit-1",
            "intruder-1",
            fapiId,
            null,
            "Murabaha stage VERIFY_PRE_SALE_ASSET_OWNERSHIP [DENIED]",
            Map.of("mandateId", "mnd-1")
        );
        assertEquals(AuditService.OUTCOME_DENIED, deniedJourneyAudit.outcome());
        assertEquals("VERIFY_PRE_SALE_ASSET_OWNERSHIP", deniedJourneyAudit.eventType());
        assertEquals("case-audit-1", deniedJourneyAudit.entityId());
    }

    private static JsonNode assertDoesNotThrowParse(String json) {
        try {
            return new ObjectMapper().readTree(json);
        } catch (Exception ex) {
            throw new AssertionError("Expected valid JSON <= 4000 chars, got: " + ex.getMessage(), ex);
        }
    }

    private static final class InMemoryAuditRepo implements SecurityAuditLogRepositoryPort {
        private final List<SecurityAuditLogRecord> records = new ArrayList<>();

        @Override
        public SecurityAuditLogRecord saveAndFlush(SecurityAuditLogRecord record) {
            records.add(record);
            return record;
        }

        @Override
        public List<SecurityAuditLogRecord> findByActorId(String actorId) {
            return records.stream().filter(r -> actorId.equals(r.actorId())).toList();
        }

        @Override
        public List<SecurityAuditLogRecord> findByEntityId(String entityId) {
            return records.stream().filter(r -> entityId.equals(r.entityId())).toList();
        }

        @Override
        public List<SecurityAuditLogRecord> findByEventType(String eventType) {
            return records.stream().filter(r -> eventType.equals(r.eventType())).toList();
        }

        @Override
        public List<SecurityAuditLogRecord> findAll() {
            return List.copyOf(records);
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
            return events.stream().filter(e -> mandateIds.contains(e.mandateId())).toList();
        }
    }
}
