package com.masrufi.framework.application.orchestration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.contracts.IslamicContractCatalogService;
import com.masrufi.framework.application.contracts.IslamicContractSummary;
import com.masrufi.framework.application.contracts.IslamicContractType;
import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.IdempotencyStore;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.murabaha.ProductFamilyBoundaryGuard;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleSet;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import com.masrufi.framework.domain.murabaha.journey.ShariaScreeningResult;
import com.masrufi.framework.domain.orchestration.ShariaOrchestrationStateException;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestration;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestrationNotFoundException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * MSF-41 BIAN Control Record orchestration service coordinating Sharia-compliant financial
 * product workflows across MasruFi's six Islamic contract archetypes with durable idempotency,
 * versioned Sharia board compliance screening, optimistic locking, CloudEvents 1.0 outbox
 * publication, and {@code REQUIRES_NEW} denied audit trails.
 */
@Service
public class ShariaProductOrchestrationService {

    public static final String EVENT_ORCHESTRATION_INITIATED = "evt.msf.orchestration.initiated.v1";
    public static final String EVENT_ORCHESTRATION_BOOKED = "evt.msf.orchestration.booked.v1";
    public static final String EVENT_ORCHESTRATION_SETTLED = "evt.msf.orchestration.settled.v1";
    public static final String EVENT_ORCHESTRATION_REVERSED = "evt.msf.orchestration.reversed.v1";
    public static final String CE_SOURCE = "urn:masrufi:msf:product-orchestration";

    private static final int MAX_IDEMPOTENCY_SCOPE_LEN = 64;
    private static final String SCOPE_INITIATE = "msf:orchestration:initiate";
    private static final String SCOPE_BOOK_PREFIX = "msf:orch:book:";
    private static final String SCOPE_SETTLE_PREFIX = "msf:orch:settle:";
    private static final String SCOPE_REVERSE_PREFIX = "msf:orch:reverse:";
    private static final String METRIC_PREFIX = "msf.product_orchestration.";

    private final IslamicContractCatalogService catalogService;
    private final ShariaBoardRuleCatalog shariaRuleCatalog;
    private final AgentMandateRepositoryPort mandateRepository;
    private final ShariaProductOrchestrationRepositoryPort orchestrationRepository;
    private final OutboxPublishPort outboxPublisher;
    private final IdempotencyStore idempotencyStore;
    private final ShariaOrchestrationAuditRecorder auditRecorder;
    private final ProductFamilyBoundaryGuard boundaryGuard;
    private final ShariaProductOrchestrationProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final MeterRegistry meterRegistry;

    @Autowired
    public ShariaProductOrchestrationService(
        IslamicContractCatalogService catalogService,
        ShariaBoardRuleCatalog shariaRuleCatalog,
        AgentMandateRepositoryPort mandateRepository,
        ShariaProductOrchestrationRepositoryPort orchestrationRepository,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ShariaOrchestrationAuditRecorder auditRecorder,
        ProductFamilyBoundaryGuard boundaryGuard,
        ShariaProductOrchestrationProperties properties,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider,
        ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this(
            catalogService,
            shariaRuleCatalog,
            mandateRepository,
            orchestrationRepository,
            outboxPublisher,
            idempotencyRepository,
            auditRecorder,
            boundaryGuard,
            properties,
            objectMapper,
            clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC(),
            meterRegistryProvider != null ? meterRegistryProvider.getIfAvailable() : null
        );
    }

    public ShariaProductOrchestrationService(
        IslamicContractCatalogService catalogService,
        ShariaBoardRuleCatalog shariaRuleCatalog,
        AgentMandateRepositoryPort mandateRepository,
        ShariaProductOrchestrationRepositoryPort orchestrationRepository,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ShariaOrchestrationAuditRecorder auditRecorder,
        ProductFamilyBoundaryGuard boundaryGuard,
        ShariaProductOrchestrationProperties properties,
        ObjectMapper objectMapper,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.catalogService = Objects.requireNonNull(catalogService, "catalogService must not be null");
        this.shariaRuleCatalog = Objects.requireNonNull(shariaRuleCatalog, "shariaRuleCatalog must not be null");
        this.mandateRepository = Objects.requireNonNull(mandateRepository, "mandateRepository must not be null");
        this.orchestrationRepository = Objects.requireNonNull(
            orchestrationRepository,
            "orchestrationRepository must not be null"
        );
        this.outboxPublisher = Objects.requireNonNull(outboxPublisher, "outboxPublisher must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.idempotencyStore = new IdempotencyStore(
            this.clock,
            Duration.ofHours(24),
            idempotencyRepository,
            this.objectMapper
        );
        this.auditRecorder = Objects.requireNonNull(auditRecorder, "auditRecorder must not be null");
        this.boundaryGuard = Objects.requireNonNull(boundaryGuard, "boundaryGuard must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.meterRegistry = meterRegistry;
    }

    @Transactional(
        isolation = Isolation.READ_COMMITTED,
        rollbackFor = {ShariaComplianceException.class, ShariaOrchestrationStateException.class}
    )
    public ShariaProductOrchestrationView initiateAndScreen(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        ShariaProductOrchestrationCommand command
    ) {
        assertFeatureEnabled();
        Objects.requireNonNull(command, "command must not be null");
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String fingerprint = buildInitiateFingerprint(command);

        return idempotencyStore.executeScoped(
            SCOPE_INITIATE,
            idempotencyKey,
            fingerprint,
            ShariaProductOrchestrationView.class,
            () -> performInitiateAndScreen(fapiInteractionId, validTraceparent, actorId, command)
        );
    }

    private ShariaProductOrchestrationView performInitiateAndScreen(
        String fapiInteractionId,
        String traceparent,
        String actorId,
        ShariaProductOrchestrationCommand command
    ) {
        Instant now = clock.instant();
        IslamicContractSummary contractSummary = catalogService.getContract(command.contractType());
        IslamicContractType contractType = contractSummary.contractType();

        AgentMandate mandate = mandateRepository.findByIdForUpdate(command.mandateId())
            .orElseThrow(() -> {
                recordDeniedAudit(
                    "ORCHESTRATION_INITIATE_DENIED",
                    command.mandateId(),
                    actorId,
                    command.mandateId(),
                    fapiInteractionId,
                    traceparent,
                    "Unknown MSF mandate: " + command.mandateId(),
                    contractType.name(),
                    command.shariaRuleVersion()
                );
                return new MandateViolationException("Unknown MSF mandate: " + command.mandateId());
            });

        String normalizedCategory = normalizeUpper(command.assetCategory(), "assetCategory");
        String normalizedCurrency = normalizeUpper(command.currency(), "currency");
        long totalObligation = safeTotalObligation(command.principalMinor(), command.profitOrRentalMinor());
        validateMandateGovernance(
            mandate,
            command.customerId(),
            normalizedCategory,
            totalObligation,
            normalizedCurrency,
            now,
            actorId,
            fapiInteractionId,
            traceparent,
            contractType.name(),
            command.shariaRuleVersion()
        );

        ShariaBoardRuleSet ruleSet = shariaRuleCatalog.findByVersion(command.shariaRuleVersion())
            .orElseThrow(() -> denySharia(
                actorId,
                command.mandateId(),
                fapiInteractionId,
                traceparent,
                contractType.name(),
                command.shariaRuleVersion(),
                "Unknown Sharia board rule version: " + command.shariaRuleVersion()
            ));

        if (properties.isRequireApprovedRuleVersion()
            && ruleSet.boardApprovalStatus() != ShariaBoardRuleSet.BoardApprovalStatus.APPROVED) {
            throw denySharia(
                actorId,
                command.mandateId(),
                fapiInteractionId,
                traceparent,
                contractType.name(),
                command.shariaRuleVersion(),
                "Sharia rule version '" + ruleSet.ruleVersion() + "' is not APPROVED (status="
                    + ruleSet.boardApprovalStatus() + ")"
            );
        }

        if (contractType == IslamicContractType.QARD_HASSAN && command.profitOrRentalMinor() != 0L) {
            throw denySharia(
                actorId,
                command.mandateId(),
                fapiInteractionId,
                traceparent,
                contractType.name(),
                command.shariaRuleVersion(),
                "QARD_HASSAN benevolent loan must have zero profit or markup (AAOIFI SS-19)"
            );
        }

        ShariaScreeningResult screeningResult;
        try {
            screeningResult = ruleSet.evaluate(
                normalizedCategory,
                command.assetDescription(),
                command.principalMinor(),
                command.profitOrRentalMinor(),
                command.supplierOwnershipVerified(),
                command.fixedNonCompoundingPrice(),
                now
            );
        } catch (ShariaComplianceException ex) {
            throw denySharia(
                actorId,
                command.mandateId(),
                fapiInteractionId,
                traceparent,
                contractType.name(),
                command.shariaRuleVersion(),
                ex.getMessage()
            );
        }

        if (!screeningResult.approved()) {
            throw denySharia(
                actorId,
                command.mandateId(),
                fapiInteractionId,
                traceparent,
                contractType.name(),
                command.shariaRuleVersion(),
                "Sharia screening failed: " + String.join("; ", screeningResult.reasons())
            );
        }

        String orchestrationId = "orch-" + UUID.randomUUID();
        ShariaProductOrchestration orchestration = ShariaProductOrchestration.initiate(
            orchestrationId,
            contractType,
            contractSummary.shariaStandard(),
            command.customerId(),
            mandate.getMandateId(),
            normalizedCategory,
            command.assetDescription(),
            command.principalMinor(),
            command.profitOrRentalMinor(),
            normalizedCurrency,
            ruleSet.ruleVersion(),
            now
        );
        orchestration.markScreenedCompliant(screeningResult.reasons(), now);
        ShariaProductOrchestration persisted = orchestrationRepository.save(orchestration);

        publishOutboxEvent(
            EVENT_ORCHESTRATION_INITIATED,
            persisted.getOrchestrationId(),
            persisted.getMandateId(),
            traceparent,
            now,
            Map.ofEntries(
                Map.entry("orchestrationId", persisted.getOrchestrationId()),
                Map.entry("contractType", persisted.getContractType().name()),
                Map.entry("shariaStandard", persisted.getShariaStandard()),
                Map.entry("customerId", persisted.getCustomerId()),
                Map.entry("mandateId", persisted.getMandateId()),
                Map.entry("principalMinor", persisted.getPrincipalMinor()),
                Map.entry("profitOrRentalMinor", persisted.getProfitOrRentalMinor()),
                Map.entry("totalObligationMinor", persisted.getTotalObligationMinor()),
                Map.entry("currency", persisted.getCurrency()),
                Map.entry("shariaRuleVersion", persisted.getShariaRuleVersion()),
                Map.entry("status", persisted.getStatus().name())
            )
        );
        auditRecorder.recordAllowed(
            "ORCHESTRATION_INITIATED",
            persisted.getOrchestrationId(),
            actorId,
            persisted.getMandateId(),
            fapiInteractionId,
            traceparent,
            "Initiated and Sharia-screened " + persisted.getContractType() + " orchestration",
            Map.of(
                "contractType", persisted.getContractType().name(),
                "shariaRuleVersion", persisted.getShariaRuleVersion(),
                "status", persisted.getStatus().name()
            )
        );
        incrementMetric("initiated", persisted.getContractType().name());
        return ShariaProductOrchestrationView.from(persisted);
    }

    @Transactional(
        isolation = Isolation.READ_COMMITTED,
        rollbackFor = {ShariaOrchestrationStateException.class}
    )
    public ShariaProductOrchestrationView bookOrchestration(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String orchestrationId
    ) {
        assertFeatureEnabled();
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String scope = boundedScope(SCOPE_BOOK_PREFIX, orchestrationId);
        String fingerprint = IdempotencyStore.fingerprint("BOOK|" + orchestrationId.trim());

        return idempotencyStore.executeScoped(
            scope,
            idempotencyKey,
            fingerprint,
            ShariaProductOrchestrationView.class,
            () -> {
                Instant now = clock.instant();
                ShariaProductOrchestration orchestration = loadForUpdate(orchestrationId);
                orchestration.book(now);
                ShariaProductOrchestration persisted = orchestrationRepository.save(orchestration);
                publishOutboxEvent(
                    EVENT_ORCHESTRATION_BOOKED,
                    persisted.getOrchestrationId(),
                    persisted.getMandateId(),
                    validTraceparent,
                    now,
                    Map.of(
                        "orchestrationId", persisted.getOrchestrationId(),
                        "contractType", persisted.getContractType().name(),
                        "status", persisted.getStatus().name(),
                        "bookedAt", persisted.getBookedAt().toString(),
                        "version", persisted.getVersion()
                    )
                );
                auditRecorder.recordAllowed(
                    "ORCHESTRATION_BOOKED",
                    persisted.getOrchestrationId(),
                    actorId,
                    persisted.getMandateId(),
                    fapiInteractionId,
                    validTraceparent,
                    "Booked Sharia product orchestration",
                    Map.of("contractType", persisted.getContractType().name(), "status", persisted.getStatus().name())
                );
                incrementMetric("booked", persisted.getContractType().name());
                return ShariaProductOrchestrationView.from(persisted);
            }
        );
    }

    @Transactional(
        isolation = Isolation.READ_COMMITTED,
        rollbackFor = {ShariaOrchestrationStateException.class}
    )
    public ShariaProductOrchestrationView settleOrchestration(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String orchestrationId
    ) {
        assertFeatureEnabled();
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String scope = boundedScope(SCOPE_SETTLE_PREFIX, orchestrationId);
        String fingerprint = IdempotencyStore.fingerprint("SETTLE|" + orchestrationId.trim());

        return idempotencyStore.executeScoped(
            scope,
            idempotencyKey,
            fingerprint,
            ShariaProductOrchestrationView.class,
            () -> {
                Instant now = clock.instant();
                ShariaProductOrchestration orchestration = loadForUpdate(orchestrationId);
                orchestration.settle(now);
                ShariaProductOrchestration persisted = orchestrationRepository.save(orchestration);
                publishOutboxEvent(
                    EVENT_ORCHESTRATION_SETTLED,
                    persisted.getOrchestrationId(),
                    persisted.getMandateId(),
                    validTraceparent,
                    now,
                    Map.of(
                        "orchestrationId", persisted.getOrchestrationId(),
                        "contractType", persisted.getContractType().name(),
                        "status", persisted.getStatus().name(),
                        "settledAt", persisted.getSettledAt().toString(),
                        "version", persisted.getVersion()
                    )
                );
                auditRecorder.recordAllowed(
                    "ORCHESTRATION_SETTLED",
                    persisted.getOrchestrationId(),
                    actorId,
                    persisted.getMandateId(),
                    fapiInteractionId,
                    validTraceparent,
                    "Settled Sharia product orchestration",
                    Map.of("contractType", persisted.getContractType().name(), "status", persisted.getStatus().name())
                );
                incrementMetric("settled", persisted.getContractType().name());
                return ShariaProductOrchestrationView.from(persisted);
            }
        );
    }

    @Transactional(
        isolation = Isolation.READ_COMMITTED,
        rollbackFor = {ShariaOrchestrationStateException.class}
    )
    public ShariaProductOrchestrationView reverseOrchestration(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String orchestrationId,
        String reason
    ) {
        assertFeatureEnabled();
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Reversal reason must not be blank");
        }
        String trimmedReason = reason.trim();
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String scope = boundedScope(SCOPE_REVERSE_PREFIX, orchestrationId);
        String fingerprint = IdempotencyStore.fingerprint("REVERSE|" + orchestrationId.trim() + "|" + trimmedReason);

        return idempotencyStore.executeScoped(
            scope,
            idempotencyKey,
            fingerprint,
            ShariaProductOrchestrationView.class,
            () -> {
                Instant now = clock.instant();
                ShariaProductOrchestration orchestration = loadForUpdate(orchestrationId);
                orchestration.reverse(trimmedReason, now);
                ShariaProductOrchestration persisted = orchestrationRepository.save(orchestration);
                publishOutboxEvent(
                    EVENT_ORCHESTRATION_REVERSED,
                    persisted.getOrchestrationId(),
                    persisted.getMandateId(),
                    validTraceparent,
                    now,
                    Map.of(
                        "orchestrationId", persisted.getOrchestrationId(),
                        "contractType", persisted.getContractType().name(),
                        "status", persisted.getStatus().name(),
                        "reversalReason", persisted.getReversalReason(),
                        "reversedAt", persisted.getReversedAt().toString(),
                        "version", persisted.getVersion()
                    )
                );
                auditRecorder.recordAllowed(
                    "ORCHESTRATION_REVERSED",
                    persisted.getOrchestrationId(),
                    actorId,
                    persisted.getMandateId(),
                    fapiInteractionId,
                    validTraceparent,
                    "Reversed Sharia product orchestration: " + persisted.getReversalReason(),
                    Map.of("contractType", persisted.getContractType().name(), "status", persisted.getStatus().name())
                );
                incrementMetric("reversed", persisted.getContractType().name());
                return ShariaProductOrchestrationView.from(persisted);
            }
        );
    }

    @Transactional(readOnly = true)
    public ShariaProductOrchestrationView getOrchestration(String orchestrationId) {
        if (orchestrationId == null || orchestrationId.isBlank()) {
            throw new IllegalArgumentException("orchestrationId must not be blank");
        }
        return orchestrationRepository.findById(orchestrationId.trim())
            .map(ShariaProductOrchestrationView::from)
            .orElseThrow(() -> new ShariaProductOrchestrationNotFoundException(orchestrationId.trim()));
    }

    @Transactional(readOnly = true)
    public List<ShariaProductOrchestrationView> listOrchestrationsByCustomer(String customerId) {
        if (customerId == null || customerId.isBlank()) {
            throw new IllegalArgumentException("customerId must not be blank");
        }
        return orchestrationRepository.findByCustomerId(customerId.trim()).stream()
            .map(ShariaProductOrchestrationView::from)
            .toList();
    }

    public static String boundedScope(String prefix, String identifier) {
        String raw = prefix + (identifier == null ? "" : identifier.trim());
        if (raw.length() <= MAX_IDEMPOTENCY_SCOPE_LEN) {
            return raw;
        }
        String hash = IdempotencyStore.fingerprint(raw).substring(0, 32);
        int maxPrefix = Math.min(prefix.length(), MAX_IDEMPOTENCY_SCOPE_LEN - hash.length());
        return prefix.substring(0, maxPrefix) + hash;
    }

    private ShariaProductOrchestration loadForUpdate(String orchestrationId) {
        if (orchestrationId == null || orchestrationId.isBlank()) {
            throw new IllegalArgumentException("orchestrationId must not be blank");
        }
        return orchestrationRepository.findByIdForUpdate(orchestrationId.trim())
            .orElseThrow(() -> new ShariaProductOrchestrationNotFoundException(orchestrationId.trim()));
    }

    private void validateMandateGovernance(
        AgentMandate mandate,
        String customerId,
        String assetCategory,
        long totalObligation,
        String currency,
        Instant now,
        String actorId,
        String fapiInteractionId,
        String traceparent,
        String contractType,
        String ruleVersion
    ) {
        String requiredScope = mandate.getScopes().contains("msf:orchestration:initiate")
            ? "msf:orchestration:initiate"
            : "msf:murabaha:request";
        try {
            mandate.authorize(requiredScope, customerId, assetCategory, totalObligation, currency, now);
        } catch (MandateViolationException ex) {
            recordDeniedAudit(
                "ORCHESTRATION_MANDATE_DENIED",
                mandate.getMandateId(),
                actorId,
                mandate.getMandateId(),
                fapiInteractionId,
                traceparent,
                ex.getMessage(),
                contractType,
                ruleVersion
            );
            throw ex;
        }
    }

    private ShariaComplianceException denySharia(
        String actorId,
        String mandateId,
        String fapiInteractionId,
        String traceparent,
        String contractType,
        String ruleVersion,
        String reason
    ) {
        recordDeniedAudit(
            "ORCHESTRATION_SHARIA_DENIED",
            mandateId,
            actorId,
            mandateId,
            fapiInteractionId,
            traceparent,
            reason,
            contractType,
            ruleVersion
        );
        incrementMetric("denied", contractType);
        return new ShariaComplianceException(reason);
    }

    private void recordDeniedAudit(
        String action,
        String entityId,
        String actorId,
        String mandateId,
        String fapiInteractionId,
        String traceparent,
        String reason,
        String contractType,
        String ruleVersion
    ) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("contractType", contractType);
        if (ruleVersion != null && !ruleVersion.isBlank()) {
            extra.put("shariaRuleVersion", ruleVersion);
        }
        auditRecorder.recordDenied(
            action,
            entityId,
            actorId,
            mandateId,
            fapiInteractionId,
            traceparent,
            reason,
            extra
        );
    }

    private void publishOutboxEvent(
        String ceType,
        String orchestrationId,
        String mandateId,
        String traceparent,
        Instant now,
        Map<String, Object> payload
    ) {
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize orchestration outbox payload", ex);
        }
        MurabahaOutboxEvent event = new MurabahaOutboxEvent(
            "ce-" + UUID.randomUUID(),
            ceType,
            MurabahaJourneyService.CLOUD_EVENTS_SPEC,
            CE_SOURCE,
            now,
            traceparent,
            mandateId,
            MurabahaJourneyService.TOPIC_ISLAMIC_EVENTS,
            orchestrationId,
            payloadJson,
            null
        );
        boundaryGuard.assertOutboxEventAllowed(event);
        outboxPublisher.publish(event);
    }

    private void assertFeatureEnabled() {
        if (!properties.isEnabled()) {
            throw new ShariaOrchestrationStateException(
                "MSF product orchestration is disabled via configuration"
            );
        }
    }

    private void incrementMetric(String outcome, String contractType) {
        if (meterRegistry != null) {
            meterRegistry.counter(METRIC_PREFIX + outcome, "contract_type", contractType).increment();
        }
    }

    private static long safeTotalObligation(long principalMinor, long profitOrRentalMinor) {
        if (principalMinor <= 0L) {
            throw new IllegalArgumentException("principalMinor must be positive");
        }
        if (profitOrRentalMinor < 0L) {
            throw new IllegalArgumentException("profitOrRentalMinor must be non-negative");
        }
        return Math.addExact(principalMinor, profitOrRentalMinor);
    }

    private static String normalizeUpper(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String buildInitiateFingerprint(ShariaProductOrchestrationCommand c) {
        String canonical = String.join(
            "|",
            safe(c.contractType()).toUpperCase(Locale.ROOT),
            safe(c.customerId()),
            safe(c.mandateId()),
            safe(c.assetCategory()).toUpperCase(Locale.ROOT),
            safe(c.assetDescription()),
            Long.toString(c.principalMinor()),
            Long.toString(c.profitOrRentalMinor()),
            safe(c.currency()).toUpperCase(Locale.ROOT),
            safe(c.shariaRuleVersion()),
            Boolean.toString(c.supplierOwnershipVerified()),
            Boolean.toString(c.fixedNonCompoundingPrice())
        );
        return IdempotencyStore.fingerprint(canonical);
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
