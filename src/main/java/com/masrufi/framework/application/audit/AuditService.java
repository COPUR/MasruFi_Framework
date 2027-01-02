package com.masrufi.framework.application.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.IdempotencyStore;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.service.PaymentReceipt;
import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Comprehensive security audit logging service (SEC-T34 / MSF-7) unifying durable relational
 * audit persistence ({@code msf_security_audit_logs}) and CloudEvents 1.0 outbox emission
 * ({@link OutboxPublishPort}) with privacy-preserving IP hashing and log-injection sanitization.
 */
@Service
public class AuditService {

    public static final String EVENT_SECURITY_AUDIT = "evt.msf.security.audit.v1";
    public static final String EVENT_SECURITY_VIOLATION = "evt.msf.security.violation.v1";
    public static final String OUTCOME_ALLOWED = "ALLOWED";
    public static final String OUTCOME_DENIED = "DENIED";
    public static final String DEFAULT_SOURCE = "urn:masrufi:msf:security-audit";
    public static final String DEFAULT_MANDATE_REF = "security-audit-service";

    private static final int MAX_EVENT_TYPE_LEN = 64;
    private static final int MAX_ACTOR_OR_ENTITY_LEN = 128;
    private static final int MAX_FAPI_ID_LEN = 128;
    private static final int MAX_USER_AGENT_LEN = 256;
    private static final int MAX_DETAIL_LEN = 512;
    private static final int MAX_METADATA_JSON_LEN = 4000;

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditService.class);

    private final SecurityAuditLogRepositoryPort auditLogRepository;
    private final OutboxPublishPort outboxPublisher;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public AuditService(
        SecurityAuditLogRepositoryPort auditLogRepository,
        OutboxPublishPort outboxPublisher,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider
    ) {
        this(
            auditLogRepository,
            outboxPublisher,
            objectMapper,
            clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }

    public AuditService(
        SecurityAuditLogRepositoryPort auditLogRepository,
        OutboxPublishPort outboxPublisher,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this.auditLogRepository = Objects.requireNonNull(auditLogRepository, "auditLogRepository must not be null");
        this.outboxPublisher = Objects.requireNonNull(outboxPublisher, "outboxPublisher must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Lightweight fallback factory for pure unit tests that do not supply a relational audit store.
     */
    public static AuditService inMemoryBacked(
        OutboxPublishPort outboxPublisher,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        return new AuditService(new InMemoryAuditRepository(), outboxPublisher, objectMapper, clock);
    }

    @Transactional
    public void logLoanCreation(
        QardHassanLoan loan,
        String userId,
        String ipAddress,
        String fiapiId,
        String userAgent
    ) {
        if (loan == null) {
            throw new IllegalArgumentException("loan must not be null");
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        if (loan.getPrincipalAmount() != null) {
            extra.put("currency", sanitize(loan.getPrincipalAmount().getCurrency(), 16));
        }
        recordUnifiedAudit(
            EVENT_SECURITY_AUDIT,
            DEFAULT_SOURCE,
            DEFAULT_MANDATE_REF,
            "LOAN_CREATION",
            loan.getId(),
            userId,
            ipAddress,
            fiapiId,
            userAgent,
            null,
            OUTCOME_ALLOWED,
            "Qard Hassan loan created",
            extra
        );
    }

    @Transactional
    public void logPaymentProcessing(
        PaymentReceipt payment,
        String userId,
        String ipAddress,
        String fiapiId,
        String userAgent
    ) {
        if (payment == null) {
            throw new IllegalArgumentException("payment must not be null");
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("paymentId", sanitize(payment.paymentId(), MAX_ACTOR_OR_ENTITY_LEN));
        if (payment.amount() != null) {
            extra.put("currency", sanitize(payment.amount().getCurrency(), 16));
        }
        recordUnifiedAudit(
            EVENT_SECURITY_AUDIT,
            DEFAULT_SOURCE,
            DEFAULT_MANDATE_REF,
            "PAYMENT_PROCESSING",
            payment.loanId(),
            userId,
            ipAddress,
            fiapiId,
            userAgent,
            null,
            OUTCOME_ALLOWED,
            "Loan repayment processed",
            extra
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logSecurityViolation(
        String violationType,
        String message,
        String userId,
        String ipAddress,
        String fiapiId
    ) {
        logSecurityViolation(violationType, message, userId, ipAddress, fiapiId, null, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logSecurityViolation(
        String violationType,
        String message,
        String userId,
        String ipAddress,
        String fiapiId,
        String userAgent,
        String traceparent
    ) {
        String safeType = sanitizeNonBlank(violationType, "SECURITY_VIOLATION", MAX_EVENT_TYPE_LEN);
        String safeMessage = sanitizeNonBlank(message, "Security control violation", MAX_DETAIL_LEN);
        String safeActor = sanitizeNonBlank(userId, "anonymous", MAX_ACTOR_OR_ENTITY_LEN);
        String safeFapiId = sanitizeNullable(fiapiId, MAX_FAPI_ID_LEN);
        String safeUserAgent = sanitizeNullable(userAgent, MAX_USER_AGENT_LEN);
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String ipFingerprint = hashIp(ipAddress);
        boolean ipPresent = ipFingerprint != null;
        Instant now = clock.instant();
        String auditId = "aud-" + UUID.randomUUID();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", auditId);
        payload.put("violationType", safeType);
        payload.put("actorId", safeActor);
        payload.put("fapiInteractionId", safeFapiId == null ? "" : safeFapiId);
        payload.put("ipPresent", ipPresent);
        if (ipFingerprint != null) {
            payload.put("ipFingerprint", ipFingerprint);
        }
        payload.put("detailSummary", safeMessage);
        payload.put("occurredAt", now.toString());

        String payloadJson = serializeMetadata(payload);
        auditLogRepository.saveAndFlush(new SecurityAuditLogRecord(
            auditId,
            safeType,
            safeType,
            safeActor,
            safeFapiId,
            validTraceparent,
            ipFingerprint,
            ipPresent,
            safeUserAgent,
            OUTCOME_DENIED,
            safeMessage,
            payloadJson,
            now
        ));

        outboxPublisher.publish(new MurabahaOutboxEvent(
            "ce-" + UUID.randomUUID(),
            EVENT_SECURITY_VIOLATION,
            MurabahaJourneyService.CLOUD_EVENTS_SPEC,
            DEFAULT_SOURCE,
            now,
            validTraceparent,
            DEFAULT_MANDATE_REF,
            MurabahaJourneyService.TOPIC_ISLAMIC_EVENTS,
            safeType,
            payloadJson,
            null
        ));

        LOGGER.warn(
            "SECURITY_VIOLATION auditId={} violationType={} actorId={} fapiInteractionId={} ipPresent={} detail={}",
            auditId,
            safeType,
            safeActor,
            safeFapiId == null ? "none" : safeFapiId,
            ipPresent,
            safeMessage
        );
    }

    @Transactional
    public void logDataAccess(
        String operation,
        String entityId,
        String userId,
        String ipAddress,
        String fiapiId
    ) {
        logDataAccess(operation, entityId, userId, ipAddress, fiapiId, null);
    }

    @Transactional
    public void logDataAccess(
        String operation,
        String entityId,
        String userId,
        String ipAddress,
        String fiapiId,
        String traceparent
    ) {
        String safeOp = sanitizeNonBlank(operation, "DATA_ACCESS", MAX_EVENT_TYPE_LEN);
        recordUnifiedAudit(
            EVENT_SECURITY_AUDIT,
            DEFAULT_SOURCE,
            DEFAULT_MANDATE_REF,
            safeOp,
            entityId,
            userId,
            ipAddress,
            fiapiId,
            null,
            traceparent,
            OUTCOME_ALLOWED,
            "Data access operation: " + safeOp,
            Map.of()
        );
    }

    @Transactional
    public SecurityAuditLogRecord recordJourneyAuditTrace(
        String eventType,
        String entityId,
        String actorId,
        String fapiInteractionId,
        String traceparent,
        String outcome,
        String detailSummary,
        Map<String, Object> extraFields
    ) {
        return persistAuditRecord(
            eventType,
            entityId,
            actorId,
            null,
            fapiInteractionId,
            null,
            traceparent,
            outcome,
            detailSummary,
            extraFields
        );
    }

    /**
     * Persists a denied Sharia/domain decision audit record in an independent transaction
     * so regulatory audit trails survive rollback of the rejected business transaction (MSF-71).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public SecurityAuditLogRecord recordDeniedJourneyAuditTrace(
        String eventType,
        String entityId,
        String actorId,
        String fapiInteractionId,
        String traceparent,
        String detailSummary,
        Map<String, Object> extraFields
    ) {
        return persistAuditRecord(
            eventType,
            entityId,
            actorId,
            null,
            fapiInteractionId,
            null,
            traceparent,
            OUTCOME_DENIED,
            detailSummary,
            extraFields
        );
    }

    @Transactional(readOnly = true)
    public List<SecurityAuditLogRecord> findAuditTrailForEntity(String entityId) {
        if (entityId == null || entityId.isBlank()) {
            return List.of();
        }
        return auditLogRepository.findByEntityId(entityId.trim());
    }

    @Transactional
    public SecurityAuditLogRecord recordUnifiedAudit(
        String ceType,
        String ceSource,
        String mandateId,
        String eventType,
        String entityId,
        String actorId,
        String ipAddress,
        String fapiInteractionId,
        String userAgent,
        String traceparent,
        String outcome,
        String detailSummary,
        Map<String, Object> extraFields
    ) {
        SecurityAuditLogRecord persisted = persistAuditRecord(
            eventType,
            entityId,
            actorId,
            ipAddress,
            fapiInteractionId,
            userAgent,
            traceparent,
            outcome,
            detailSummary,
            extraFields
        );

        outboxPublisher.publish(new MurabahaOutboxEvent(
            "ce-" + UUID.randomUUID(),
            sanitizeNonBlank(ceType, EVENT_SECURITY_AUDIT, 128),
            MurabahaJourneyService.CLOUD_EVENTS_SPEC,
            sanitizeNonBlank(ceSource, DEFAULT_SOURCE, 255),
            persisted.occurredAt(),
            persisted.traceparent(),
            sanitizeNonBlank(mandateId, DEFAULT_MANDATE_REF, 64),
            MurabahaJourneyService.TOPIC_ISLAMIC_EVENTS,
            persisted.entityId(),
            persisted.metadataJson(),
            null
        ));
        return persisted;
    }

    private SecurityAuditLogRecord persistAuditRecord(
        String eventType,
        String entityId,
        String actorId,
        String ipAddress,
        String fapiInteractionId,
        String userAgent,
        String traceparent,
        String outcome,
        String detailSummary,
        Map<String, Object> extraFields
    ) {
        Instant now = clock.instant();
        String auditId = "aud-" + UUID.randomUUID();
        String safeEventType = sanitizeNonBlank(eventType, "SECURITY_AUDIT", MAX_EVENT_TYPE_LEN);
        String safeEntityId = sanitizeNonBlank(entityId, "unknown", MAX_ACTOR_OR_ENTITY_LEN);
        String safeActorId = sanitizeNonBlank(actorId, "anonymous", MAX_ACTOR_OR_ENTITY_LEN);
        String safeFapiId = sanitizeNullable(fapiInteractionId, MAX_FAPI_ID_LEN);
        String safeUserAgent = sanitizeNullable(userAgent, MAX_USER_AGENT_LEN);
        String safeOutcome = sanitizeNonBlank(outcome, OUTCOME_ALLOWED, 32);
        String safeDetail = sanitizeNonBlank(detailSummary, safeEventType, MAX_DETAIL_LEN);
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String ipFingerprint = hashIp(ipAddress);
        boolean ipPresent = ipFingerprint != null;

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", auditId);
        payload.put("entityId", safeEntityId);
        payload.put("actorId", safeActorId);
        payload.put("action", safeEventType);
        payload.put("outcome", safeOutcome);
        payload.put("fapiInteractionId", safeFapiId == null ? "" : safeFapiId);
        payload.put("ipPresent", ipPresent);
        if (ipFingerprint != null) {
            payload.put("ipFingerprint", ipFingerprint);
        }
        if (safeUserAgent != null) {
            payload.put("userAgent", safeUserAgent);
        }
        payload.put("detailSummary", safeDetail);
        Map<String, Object> sanitizedMetadata = sanitizeMetadataMap(extraFields, 0);
        if (!sanitizedMetadata.isEmpty()) {
            payload.put("metadata", sanitizedMetadata);
        }
        payload.put("occurredAt", now.toString());

        String payloadJson = serializeMetadata(payload);
        SecurityAuditLogRecord persisted = auditLogRepository.saveAndFlush(new SecurityAuditLogRecord(
            auditId,
            safeEventType,
            safeEntityId,
            safeActorId,
            safeFapiId,
            validTraceparent,
            ipFingerprint,
            ipPresent,
            safeUserAgent,
            safeOutcome,
            safeDetail,
            payloadJson,
            now
        ));

        LOGGER.info(
            "SECURITY_AUDIT auditId={} eventType={} entityId={} actorId={} outcome={} fapiInteractionId={} ipPresent={}",
            auditId,
            safeEventType,
            safeEntityId,
            safeActorId,
            safeOutcome,
            safeFapiId == null ? "none" : safeFapiId,
            ipPresent
        );
        return persisted;
    }

    private static Map<String, Object> sanitizeMetadataMap(Map<?, ?> raw, int depth) {
        if (raw == null || raw.isEmpty() || depth >= 4) {
            return Map.of();
        }
        Map<String, Object> sanitized = new LinkedHashMap<>();
        raw.forEach((k, v) -> {
            if (k != null && v != null) {
                String keyStr = sanitize(String.valueOf(k), 64);
                if (!keyStr.isEmpty()) {
                    if (v instanceof Map<?, ?> nested) {
                        sanitized.put(keyStr, sanitizeMetadataMap(nested, depth + 1));
                    } else if (v instanceof String str) {
                        sanitized.put(keyStr, sanitize(str, MAX_DETAIL_LEN));
                    } else {
                        sanitized.put(keyStr, v);
                    }
                }
            }
        });
        return sanitized;
    }

    public static String hashIp(String ipAddress) {
        if (ipAddress == null || ipAddress.isBlank()) {
            return null;
        }
        return IdempotencyStore.fingerprint(ipAddress.trim());
    }

    public static String sanitize(String value, int maxLength) {
        return SecretRedactor.sanitizeAndRedact(value, maxLength);
    }

    private static String sanitizeNullable(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String sanitized = sanitize(value, maxLength);
        return sanitized.isEmpty() ? null : sanitized;
    }

    private static String sanitizeNonBlank(String value, String fallback, int maxLength) {
        String sanitized = sanitizeNullable(value, maxLength);
        return sanitized == null ? fallback : sanitized;
    }

    private String serializeMetadata(Map<String, Object> payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            if (json.length() <= MAX_METADATA_JSON_LEN) {
                return json;
            }
            Map<String, Object> trimmed = new LinkedHashMap<>(payload);
            if (trimmed.containsKey("metadata")) {
                trimmed.put("metadata", Map.of("_truncated", true));
                String compact = objectMapper.writeValueAsString(trimmed);
                if (compact.length() <= MAX_METADATA_JSON_LEN) {
                    return compact;
                }
            }
            Object detailObj = trimmed.get("detailSummary");
            if (detailObj instanceof String detailStr && detailStr.length() > 128) {
                trimmed.put("detailSummary", detailStr.substring(0, 128));
                String compact = objectMapper.writeValueAsString(trimmed);
                if (compact.length() <= MAX_METADATA_JSON_LEN) {
                    return compact;
                }
            }
            return objectMapper.writeValueAsString(Map.of("_truncated", true));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize security audit metadata", ex);
        }
    }

    private static final class InMemoryAuditRepository implements SecurityAuditLogRepositoryPort {
        private final List<SecurityAuditLogRecord> records = new CopyOnWriteArrayList<>();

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
}
