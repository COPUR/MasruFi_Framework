package com.masrufi.framework.application.murabaha;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseNotFoundException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaInstallment;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import com.masrufi.framework.domain.murabaha.journey.ShariaScreeningResult;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Orchestrates the bounded MSF-J1 (LN-19) Murabaha financing journey with family-local
 * mandates, versioned Sharia screening, HITL signature enforcement, idempotency, and
 * CloudEvents outbox emission.
 */
@Service
public class MurabahaJourneyService {

    public static final String TOPIC_ISLAMIC_EVENTS = "amanahfi.islamic.events";
    public static final String CLOUD_EVENTS_SPEC = "1.0";
    public static final String CLOUD_EVENTS_SOURCE = "urn:masrufi:msf:murabaha";

    private static final Pattern NON_ZERO_TRACEPARENT = Pattern.compile(
        "^00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$"
    );
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ShariaBoardRuleCatalog ruleCatalog;
    private final OutboxPublishPort outboxPublisher;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final IdempotencyStore idempotencyStore;
    private final Map<String, AgentMandate> mandates = new ConcurrentHashMap<>();
    private final Map<String, MurabahaFinancingCase> cases = new ConcurrentHashMap<>();

    @Autowired
    public MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        OutboxPublishPort outboxPublisher,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider
    ) {
        this(ruleCatalog, outboxPublisher, objectMapper, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    public MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        OutboxPublishPort outboxPublisher,
        ObjectMapper objectMapper
    ) {
        this(ruleCatalog, outboxPublisher, objectMapper, Clock.systemUTC());
    }

    MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        OutboxPublishPort outboxPublisher,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this.ruleCatalog = Objects.requireNonNull(ruleCatalog, "ruleCatalog must not be null");
        this.outboxPublisher = Objects.requireNonNull(outboxPublisher, "outboxPublisher must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.idempotencyStore = new IdempotencyStore(clock, Duration.ofHours(24));
    }

    public AgentMandate createMandate(
        String idempotencyKey,
        String agentId,
        String customerId,
        Set<String> scopes,
        long maxFinancingMinor,
        long dailyAggregateCapMinor,
        String currency,
        Set<String> allowedAssetCategories,
        Instant expiresAt
    ) {
        String fp = IdempotencyStore.fingerprint(
            "createMandate:" + agentId + "|" + customerId + "|" + scopes + "|"
                + maxFinancingMinor + "|" + dailyAggregateCapMinor + "|" + currency + "|"
                + allowedAssetCategories + "|" + expiresAt
        );
        return idempotencyStore.execute("mandate:create:" + idempotencyKey, fp, () -> {
            String mandateId = "mnd-" + UUID.randomUUID().toString().substring(0, 12);
            AgentMandate mandate = new AgentMandate(
                mandateId,
                agentId,
                customerId,
                scopes,
                maxFinancingMinor,
                dailyAggregateCapMinor,
                currency,
                allowedAssetCategories,
                expiresAt
            );
            mandates.put(mandateId, mandate);
            return mandate;
        });
    }

    public AgentMandate getMandate(String mandateId) {
        AgentMandate mandate = mandates.get(mandateId);
        if (mandate == null) {
            throw new MurabahaCaseNotFoundException("Mandate not found: " + mandateId);
        }
        return mandate;
    }

    public AgentMandate revokeMandate(String idempotencyKey, String mandateId, String reason) {
        String fp = IdempotencyStore.fingerprint("revokeMandate:" + mandateId + "|" + reason);
        return idempotencyStore.execute("mandate:revoke:" + idempotencyKey, fp, () -> {
            AgentMandate mandate = getMandate(mandateId);
            mandate.revoke();
            return mandate;
        });
    }

    public MurabahaFinancingCase requestFinancing(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String mandateId,
        String customerId,
        String assetCategory,
        String assetDescription,
        String supplierRef,
        long costPriceMinor,
        long proposedMarkupMinor,
        String currency,
        int installmentCount,
        String shariaRuleVersion
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint(
            "request:" + mandateId + "|" + customerId + "|" + assetCategory + "|" + assetDescription + "|"
                + supplierRef + "|" + costPriceMinor + "|" + proposedMarkupMinor + "|" + currency + "|"
                + installmentCount + "|" + shariaRuleVersion
        );
        return idempotencyStore.execute("murabaha:request:" + idempotencyKey, fp, () -> {
            AgentMandate mandate = requireMandate(mandateId);
            long totalSaleMinor = Math.addExact(costPriceMinor, proposedMarkupMinor);
            try {
                mandate.authorize(
                    "msf:murabaha:request",
                    customerId,
                    assetCategory,
                    totalSaleMinor,
                    currency,
                    clock.instant()
                );
            } catch (MandateViolationException ex) {
                emitAuditEvent(
                    "uncreated", mandateId, actorId, "AGENT", "REQUEST_FINANCING",
                    "DENIED", shariaRuleVersion, fapiInteractionId, validTraceparent
                );
                throw ex;
            }

            String caseId = "mrb-" + UUID.randomUUID().toString().substring(0, 12);
            MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
                caseId,
                mandateId,
                customerId,
                assetCategory,
                assetDescription,
                supplierRef,
                costPriceMinor,
                proposedMarkupMinor,
                currency,
                installmentCount,
                shariaRuleVersion
            );
            mandate.recordUsage(totalSaleMinor);
            cases.put(caseId, financingCase);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("caseId", financingCase.getCaseId());
            payload.put("mandateId", mandateId);
            payload.put("customerId", customerId);
            payload.put("assetCategory", assetCategory);
            payload.put("supplierRef", supplierRef);
            payload.put("costPriceMinor", costPriceMinor);
            payload.put("proposedMarkupMinor", proposedMarkupMinor);
            payload.put("currency", currency);
            payload.put("installmentCount", installmentCount);
            payload.put("shariaRuleVersion", shariaRuleVersion);

            emitConfirmedEvent("evt.msf.murabaha.requested.v1", caseId, mandateId, validTraceparent, payload);
            emitAuditEvent(
                caseId, mandateId, actorId, "AGENT", "REQUEST_FINANCING",
                "ALLOWED", shariaRuleVersion, fapiInteractionId, validTraceparent
            );
            return financingCase;
        });
    }

    public MurabahaFinancingCase screenFinancing(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String caseId,
        String mandateId,
        boolean supplierOwnershipVerified,
        boolean fixedNonCompoundingPrice
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint(
            "screen:" + caseId + "|" + mandateId + "|" + supplierOwnershipVerified + "|" + fixedNonCompoundingPrice
        );
        return idempotencyStore.execute("murabaha:screen:" + idempotencyKey, fp, () -> {
            MurabahaFinancingCase financingCase = getCase(caseId);
            AgentMandate mandate = requireMandate(mandateId);
            mandate.authorize(
                "msf:murabaha:screen",
                financingCase.getCustomerId(),
                financingCase.getAssetCategory(),
                0L,
                financingCase.getCurrency(),
                clock.instant()
            );

            ShariaScreeningResult result;
            try {
                result = financingCase.screen(
                    ruleCatalog,
                    supplierOwnershipVerified,
                    fixedNonCompoundingPrice,
                    clock.instant()
                );
            } catch (ShariaComplianceException ex) {
                emitAuditEvent(
                    caseId, mandateId, actorId, "AGENT", "SHARIA_SCREENING",
                    "DENIED", financingCase.getShariaRuleVersion(), fapiInteractionId, validTraceparent
                );
                throw ex;
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("caseId", caseId);
            payload.put("mandateId", mandateId);
            payload.put("shariaRuleVersion", result.ruleVersion());
            payload.put("approved", result.approved());
            payload.put("reasons", result.reasons());
            payload.put("evaluatedAt", result.evaluatedAt().toString());

            emitConfirmedEvent("evt.msf.murabaha.sharia-screened.v1", caseId, mandateId, validTraceparent, payload);
            emitAuditEvent(
                caseId,
                mandateId,
                actorId,
                "AGENT",
                "SHARIA_SCREENING",
                result.approved() ? "ALLOWED" : "DENIED",
                result.ruleVersion(),
                fapiInteractionId,
                validTraceparent
            );
            if (!result.approved()) {
                throw new ShariaComplianceException(String.join("; ", result.reasons()));
            }
            return financingCase;
        });
    }

    public MurabahaFinancingCase prepareContract(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String caseId,
        String mandateId,
        String assetAcquisitionRef
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint("contract:" + caseId + "|" + mandateId + "|" + assetAcquisitionRef);
        return idempotencyStore.execute("murabaha:contract:" + idempotencyKey, fp, () -> {
            MurabahaFinancingCase financingCase = getCase(caseId);
            AgentMandate mandate = requireMandate(mandateId);
            mandate.authorize(
                "msf:murabaha:contract",
                financingCase.getCustomerId(),
                financingCase.getAssetCategory(),
                0L,
                financingCase.getCurrency(),
                clock.instant()
            );

            financingCase.prepareContract(assetAcquisitionRef);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("caseId", caseId);
            payload.put("mandateId", mandateId);
            payload.put("assetAcquisitionRef", assetAcquisitionRef);
            payload.put("costPriceMinor", financingCase.getCostPriceMinor());
            payload.put("markupMinor", financingCase.getMarkupMinor());
            payload.put("totalSaleMinor", financingCase.getTotalSaleMinor());
            payload.put("currency", financingCase.getCurrency());
            payload.put("awaitingHumanSignature", true);

            emitConfirmedEvent("evt.msf.murabaha.contract-prepared.v1", caseId, mandateId, validTraceparent, payload);
            emitAuditEvent(
                caseId, mandateId, actorId, "AGENT", "PREPARE_CONTRACT",
                "ALLOWED", financingCase.getShariaRuleVersion(), fapiInteractionId, validTraceparent
            );
            return financingCase;
        });
    }

    public MurabahaFinancingCase signContract(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String caseId,
        String humanSignerId,
        String signatureReference,
        boolean approved
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint(
            "sign:" + caseId + "|" + humanSignerId + "|" + signatureReference + "|" + approved
        );
        return idempotencyStore.execute("murabaha:sign:" + idempotencyKey, fp, () -> {
            MurabahaFinancingCase financingCase = getCase(caseId);
            Instant now = clock.instant();
            financingCase.recordHumanSignature(humanSignerId, signatureReference, approved, now);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("caseId", caseId);
            payload.put("mandateId", financingCase.getMandateId());
            payload.put("humanSignerId", humanSignerId);
            payload.put("signatureReference", signatureReference);
            payload.put("approved", approved);
            payload.put("signedAt", now.toString());

            emitConfirmedEvent(
                "evt.msf.murabaha.contract-signed.v1",
                caseId,
                financingCase.getMandateId(),
                validTraceparent,
                payload
            );
            emitAuditEvent(
                caseId,
                financingCase.getMandateId(),
                humanSignerId,
                "HUMAN_SIGNER",
                "HITL_SIGNATURE",
                approved ? "ALLOWED" : "DENIED",
                financingCase.getShariaRuleVersion(),
                fapiInteractionId,
                validTraceparent
            );
            return financingCase;
        });
    }

    public MurabahaFinancingCase generateSchedule(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String caseId,
        String mandateId,
        LocalDate firstDueDate
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint("schedule:" + caseId + "|" + mandateId + "|" + firstDueDate);
        return idempotencyStore.execute("murabaha:schedule:" + idempotencyKey, fp, () -> {
            MurabahaFinancingCase financingCase = getCase(caseId);
            AgentMandate mandate = requireMandate(mandateId);
            mandate.authorize(
                "msf:murabaha:schedule",
                financingCase.getCustomerId(),
                financingCase.getAssetCategory(),
                0L,
                financingCase.getCurrency(),
                clock.instant()
            );

            List<MurabahaInstallment> schedule = financingCase.generateSchedule(firstDueDate);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("caseId", caseId);
            payload.put("mandateId", mandateId);
            payload.put("totalSaleMinor", financingCase.getTotalSaleMinor());
            payload.put("currency", financingCase.getCurrency());
            payload.put("installmentCount", schedule.size());
            payload.put("firstDueDate", firstDueDate.toString());

            emitConfirmedEvent(
                "evt.msf.murabaha.schedule-generated.v1",
                caseId,
                mandateId,
                validTraceparent,
                payload
            );
            emitAuditEvent(
                caseId, mandateId, actorId, "AGENT", "GENERATE_SCHEDULE",
                "ALLOWED", financingCase.getShariaRuleVersion(), fapiInteractionId, validTraceparent
            );
            return financingCase;
        });
    }

    public MurabahaFinancingCase getCase(String caseId) {
        MurabahaFinancingCase financingCase = cases.get(caseId);
        if (financingCase == null) {
            throw new MurabahaCaseNotFoundException("Murabaha case not found: " + caseId);
        }
        return financingCase;
    }

    public List<MurabahaOutboxEvent> getOutboxEvents(String caseId) {
        if (caseId == null || caseId.isBlank()) {
            return outboxPublisher.findAll();
        }
        return outboxPublisher.findByCaseId(caseId);
    }

    private AgentMandate requireMandate(String mandateId) {
        AgentMandate mandate = mandates.get(mandateId);
        if (mandate == null) {
            throw new MandateViolationException("Mandate not found: " + mandateId);
        }
        return mandate;
    }

    private void emitAuditEvent(
        String caseId,
        String mandateId,
        String actorId,
        String actorType,
        String decisionStage,
        String outcome,
        String shariaRuleVersion,
        String fapiInteractionId,
        String traceparent
    ) {
        Map<String, Object> auditPayload = new LinkedHashMap<>();
        auditPayload.put("caseId", caseId);
        auditPayload.put("mandateId", mandateId);
        auditPayload.put("actorId", actorId);
        auditPayload.put("actorType", actorType);
        auditPayload.put("decisionStage", decisionStage);
        auditPayload.put("outcome", outcome);
        auditPayload.put("shariaRuleVersion", shariaRuleVersion);
        auditPayload.put("fapiInteractionId", fapiInteractionId);
        auditPayload.put("occurredAt", clock.instant().toString());
        emitConfirmedEvent("evt.msf.murabaha.audit.v1", caseId, mandateId, traceparent, auditPayload);
    }

    private void emitConfirmedEvent(
        String ceType,
        String partitionKey,
        String mandateId,
        String traceparent,
        Map<String, Object> payload
    ) {
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize event payload", ex);
        }
        MurabahaOutboxEvent event = new MurabahaOutboxEvent(
            UUID.randomUUID().toString(),
            ceType,
            CLOUD_EVENTS_SPEC,
            CLOUD_EVENTS_SOURCE,
            clock.instant(),
            traceparent,
            mandateId,
            TOPIC_ISLAMIC_EVENTS,
            partitionKey,
            payloadJson,
            null
        );
        outboxPublisher.publish(event);
    }

    public static String resolveTraceparent(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return String.format(
                "00-%016x%016x-%016x-01",
                nonZeroRandomLong(),
                nonZeroRandomLong(),
                nonZeroRandomLong()
            );
        }
        if (!NON_ZERO_TRACEPARENT.matcher(candidate).matches()) {
            throw new IllegalArgumentException("Invalid W3C traceparent header");
        }
        return candidate;
    }

    private static long nonZeroRandomLong() {
        long value;
        do {
            value = SECURE_RANDOM.nextLong();
        } while (value == 0L);
        return value;
    }
}
