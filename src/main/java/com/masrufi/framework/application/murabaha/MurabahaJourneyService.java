package com.masrufi.framework.application.murabaha;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.audit.SecretRedactor;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitchEngagedException;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseNotFoundException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaInstallment;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleSet;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.ProfitRateDisclosureSpringDataRepository;
import com.masrufi.framework.domain.murabaha.journey.ShariaScreeningResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates the bounded MSF-J1 (LN-19) Murabaha financing journey with family-local
 * mandates, caller ownership & dual-control HITL binding, pessimistic DB locks,
 * versioned Sharia screening, durable idempotency (including 422 replays), and
 * transactional CloudEvents outbox emission.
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
    private final AgentMandateRepositoryPort mandateRepository;
    private final MurabahaCaseRepositoryPort caseRepository;
    private final OutboxPublishPort outboxPublisher;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final IdempotencyStore idempotencyStore;
    private final MurabahaRepaymentLedgerPort repaymentLedger;
    private final AgentKillSwitchService killSwitchService;
    private final MurabahaAssetOwnershipProperties assetOwnershipProperties;
    private final MeterRegistry meterRegistry;
    private final AuditService auditService;
    private final MurabahaObservabilityProperties observabilityProperties;
    private final ObservationRegistry observationRegistry;
    private ProfitRateDisclosureSpringDataRepository profitRateDisclosureRepository;

    @Autowired(required = false)
    public void setProfitRateDisclosureRepository(ProfitRateDisclosureSpringDataRepository profitRateDisclosureRepository) {
        this.profitRateDisclosureRepository = profitRateDisclosureRepository;
    }

    @Autowired
    public MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider,
        ObjectProvider<MurabahaRepaymentLedgerPort> repaymentLedgerProvider,
        ObjectProvider<IdempotencyProperties> idempotencyPropertiesProvider,
        ObjectProvider<AgentKillSwitchService> killSwitchServiceProvider,
        ObjectProvider<MurabahaAssetOwnershipProperties> assetOwnershipPropertiesProvider,
        ObjectProvider<MeterRegistry> meterRegistryProvider,
        ObjectProvider<AuditService> auditServiceProvider,
        ObjectProvider<MurabahaObservabilityProperties> observabilityPropertiesProvider,
        ObjectProvider<ObservationRegistry> observationRegistryProvider
    ) {
        this(
            ruleCatalog,
            mandateRepository,
            caseRepository,
            outboxPublisher,
            idempotencyRepository,
            objectMapper,
            clockProvider.getIfAvailable(Clock::systemUTC),
            repaymentLedgerProvider.getIfAvailable(),
            idempotencyPropertiesProvider != null
                ? idempotencyPropertiesProvider.getIfAvailable(IdempotencyProperties::new)
                : new IdempotencyProperties(),
            killSwitchServiceProvider != null ? killSwitchServiceProvider.getIfAvailable() : null,
            assetOwnershipPropertiesProvider != null
                ? assetOwnershipPropertiesProvider.getIfAvailable(MurabahaAssetOwnershipProperties::new)
                : new MurabahaAssetOwnershipProperties(),
            meterRegistryProvider != null ? meterRegistryProvider.getIfAvailable() : null,
            auditServiceProvider != null ? auditServiceProvider.getIfAvailable() : null,
            observabilityPropertiesProvider != null
                ? observabilityPropertiesProvider.getIfAvailable(MurabahaObservabilityProperties::new)
                : new MurabahaObservabilityProperties(),
            observationRegistryProvider != null ? observationRegistryProvider.getIfAvailable() : null
        );
    }

    public MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper
    ) {
        this(
            ruleCatalog,
            mandateRepository,
            caseRepository,
            outboxPublisher,
            idempotencyRepository,
            objectMapper,
            Clock.systemUTC(),
            null,
            new IdempotencyProperties()
        );
    }

    public MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this(
            ruleCatalog,
            mandateRepository,
            caseRepository,
            outboxPublisher,
            idempotencyRepository,
            objectMapper,
            clock,
            null,
            new IdempotencyProperties()
        );
    }

    public MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        Clock clock,
        MurabahaRepaymentLedgerPort repaymentLedger
    ) {
        this(
            ruleCatalog,
            mandateRepository,
            caseRepository,
            outboxPublisher,
            idempotencyRepository,
            objectMapper,
            clock,
            repaymentLedger,
            new IdempotencyProperties()
        );
    }

    private MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        Clock clock,
        MurabahaRepaymentLedgerPort repaymentLedger,
        IdempotencyProperties idempotencyProperties
    ) {
        this(
            ruleCatalog,
            mandateRepository,
            caseRepository,
            outboxPublisher,
            idempotencyRepository,
            objectMapper,
            clock,
            repaymentLedger,
            idempotencyProperties,
            null
        );
    }

    private MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        Clock clock,
        MurabahaRepaymentLedgerPort repaymentLedger,
        IdempotencyProperties idempotencyProperties,
        AgentKillSwitchService killSwitchService
    ) {
        this(
            ruleCatalog,
            mandateRepository,
            caseRepository,
            outboxPublisher,
            idempotencyRepository,
            objectMapper,
            clock,
            repaymentLedger,
            idempotencyProperties,
            killSwitchService,
            new MurabahaAssetOwnershipProperties(),
            null,
            null,
            new MurabahaObservabilityProperties(),
            null
        );
    }

    private MurabahaJourneyService(
        ShariaBoardRuleCatalog ruleCatalog,
        AgentMandateRepositoryPort mandateRepository,
        MurabahaCaseRepositoryPort caseRepository,
        OutboxPublishPort outboxPublisher,
        IdempotencyRepositoryPort idempotencyRepository,
        ObjectMapper objectMapper,
        Clock clock,
        MurabahaRepaymentLedgerPort repaymentLedger,
        IdempotencyProperties idempotencyProperties,
        AgentKillSwitchService killSwitchService,
        MurabahaAssetOwnershipProperties assetOwnershipProperties,
        MeterRegistry meterRegistry,
        AuditService auditService,
        MurabahaObservabilityProperties observabilityProperties,
        ObservationRegistry observationRegistry
    ) {
        this.ruleCatalog = Objects.requireNonNull(ruleCatalog, "ruleCatalog must not be null");
        this.mandateRepository = Objects.requireNonNull(mandateRepository, "mandateRepository must not be null");
        this.caseRepository = Objects.requireNonNull(caseRepository, "caseRepository must not be null");
        this.outboxPublisher = Objects.requireNonNull(outboxPublisher, "outboxPublisher must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.repaymentLedger = repaymentLedger;
        this.killSwitchService = killSwitchService;
        this.assetOwnershipProperties = Objects.requireNonNull(
            assetOwnershipProperties,
            "assetOwnershipProperties must not be null"
        );
        this.meterRegistry = meterRegistry;
        this.auditService = auditService;
        this.observabilityProperties = observabilityProperties != null
            ? observabilityProperties
            : new MurabahaObservabilityProperties();
        this.observationRegistry = observationRegistry;
        IdempotencyProperties props = Objects.requireNonNull(
            idempotencyProperties,
            "idempotencyProperties must not be null"
        );
        this.idempotencyStore = new IdempotencyStore(
            this.clock,
            props.getTtlDuration(),
            Objects.requireNonNull(idempotencyRepository, "idempotencyRepository must not be null"),
            this.objectMapper,
            props.getMaxInMemoryEntries()
        );
    }

    @Transactional
    public AgentMandate createMandate(
        String idempotencyKey,
        String principalId,
        String agentId,
        String customerId,
        Set<String> scopes,
        long maxFinancingMinor,
        long dailyAggregateCapMinor,
        String currency,
        Set<String> allowedAssetCategories,
        Instant expiresAt
    ) {
        if (!Objects.equals(principalId, agentId)) {
            throw new MandateViolationException("Authenticated principal does not match mandate agentId");
        }
        String fp = IdempotencyStore.fingerprint(
            "createMandate:" + principalId + "|" + agentId + "|" + customerId + "|" + scopes + "|"
                + maxFinancingMinor + "|" + dailyAggregateCapMinor + "|" + currency + "|"
                + allowedAssetCategories + "|" + expiresAt
        );
        return idempotencyStore.executeScoped("mandate:create:" + principalId, idempotencyKey, fp, AgentMandate.class, () -> {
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
            return mandateRepository.save(mandate);
        });
    }

    @Transactional(readOnly = true)
    public AgentMandate getMandate(String mandateId, String principalId, boolean shariaAuditor) {
        AgentMandate mandate = findMandateOrThrowNotFound(mandateId);
        if (!shariaAuditor && !Objects.equals(principalId, mandate.getAgentId())) {
            throw new MandateViolationException("Caller is not authorized to read mandate: " + mandateId);
        }
        return mandate;
    }

    @Transactional
    public AgentMandate revokeMandate(
        String idempotencyKey,
        String principalId,
        boolean shariaAuditor,
        String mandateId,
        String reason
    ) {
        return revokeMandate(idempotencyKey, UUID.randomUUID().toString(), null, principalId, shariaAuditor, false, mandateId, reason);
    }

    @Transactional
    public AgentMandate revokeMandate(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String principalId,
        boolean shariaAuditor,
        boolean humanSigner,
        String mandateId,
        String reason
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint(
            "revokeMandate:" + principalId + "|" + shariaAuditor + "|" + humanSigner + "|" + mandateId + "|" + reason
        );
        return idempotencyStore.executeScoped("mandate:revoke:" + principalId, idempotencyKey, fp, AgentMandate.class, () -> {
            AgentMandate mandate = mandateRepository.findByIdForUpdate(mandateId)
                .orElseThrow(() -> new MurabahaCaseNotFoundException("Mandate not found: " + mandateId));
            boolean authorizedCustomer = Objects.equals(principalId, mandate.getCustomerId())
                || (humanSigner && !Objects.equals(principalId, mandate.getAgentId()));
            if (!shariaAuditor && !Objects.equals(principalId, mandate.getAgentId()) && !authorizedCustomer) {
                throw new MandateViolationException("Caller is not authorized to revoke mandate: " + mandateId);
            }
            mandate.revoke();
            AgentMandate savedMandate = mandateRepository.save(mandate);

            String actorType = shariaAuditor ? "SHARIA_AUDITOR" : (authorizedCustomer ? "HUMAN_SIGNER" : "AGENT");
            for (MurabahaFinancingCase c : caseRepository.findByMandateIdForUpdate(mandateId)) {
                if (c.cancelOnMandateRevoked()) {
                    MurabahaFinancingCase savedCase = caseRepository.save(c);
                    emitAuditEvent(
                        savedCase.getCaseId(),
                        mandateId,
                        principalId,
                        actorType,
                        "MANDATE_REVOKED_CANCEL",
                        "CANCELLED",
                        savedCase.getShariaRuleVersion(),
                        fapiInteractionId,
                        validTraceparent
                    );
                }
            }
            return savedMandate;
        });
    }

    @Transactional(noRollbackFor = MandateViolationException.class)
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
        if (killSwitchService != null) {
            killSwitchService.assertAgentAllowed(actorId);
        }
        String fp = IdempotencyStore.fingerprint(
            "request:" + actorId + "|" + mandateId + "|" + customerId + "|" + assetCategory + "|"
                + assetDescription + "|" + supplierRef + "|" + costPriceMinor + "|"
                + proposedMarkupMinor + "|" + currency + "|" + installmentCount + "|" + shariaRuleVersion
        );
        return idempotencyStore.executeScoped(
            "murabaha:request:" + actorId,
            idempotencyKey,
            fp,
            MurabahaFinancingCase.class,
            () -> {
                AgentMandate mandate = requireOwnedMandateForUpdate(mandateId, actorId);
                long totalSaleMinor = Math.addExact(costPriceMinor, proposedMarkupMinor);
                Instant now = clock.instant();
                try {
                    mandate.authorizeAndRecordUsage(
                        "msf:murabaha:request",
                        customerId,
                        assetCategory,
                        totalSaleMinor,
                        currency,
                        now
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
                mandateRepository.save(mandate);
                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);

                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("caseId", savedCase.getCaseId());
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
                return savedCase;
            }
        );
    }

    @Transactional(noRollbackFor = ShariaComplianceException.class)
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
        if (killSwitchService != null) {
            killSwitchService.assertAgentAllowed(actorId);
        }
        String fp = IdempotencyStore.fingerprint(
            "screen:" + actorId + "|" + caseId + "|" + mandateId + "|"
                + supplierOwnershipVerified + "|" + fixedNonCompoundingPrice
        );
        return idempotencyStore.executeScoped(
            "murabaha:screen:" + actorId,
            idempotencyKey,
            fp,
            MurabahaFinancingCase.class,
            () -> {
                MurabahaFinancingCase financingCase = requireCaseForUpdate(caseId);
                AgentMandate mandate = requireCaseMandateForUpdate(financingCase, mandateId, actorId);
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

                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);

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
                return savedCase;
            }
        );
    }

    @Transactional(noRollbackFor = MurabahaStateConflictException.class)
    public MurabahaFinancingCase recordFinancierAssetOwnership(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String caseId,
        String mandateId,
        boolean financierOwned,
        String assetAcquisitionRef,
        String ownershipEvidenceRef
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        if (killSwitchService != null) {
            killSwitchService.assertAgentAllowed(actorId);
        }
        String fp = IdempotencyStore.fingerprint(
            "asset-ownership:" + actorId + "|" + caseId + "|" + mandateId + "|" + financierOwned
                + "|" + assetAcquisitionRef + "|" + ownershipEvidenceRef
        );
        return idempotencyStore.executeScoped(
            "murabaha:asset-ownership:" + actorId,
            idempotencyKey,
            fp,
            MurabahaFinancingCase.class,
            () -> {
                MurabahaFinancingCase financingCase = requireCaseForUpdate(caseId);
                AgentMandate mandate = requireCaseMandateForUpdate(financingCase, mandateId, actorId);
                Instant now = clock.instant();
                mandate.authorize(
                    "msf:murabaha:contract",
                    financingCase.getCustomerId(),
                    financingCase.getAssetCategory(),
                    0L,
                    financingCase.getCurrency(),
                    now
                );
                financingCase.recordFinancierAssetOwnership(
                    financierOwned,
                    assetAcquisitionRef,
                    ownershipEvidenceRef,
                    now
                );
                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);
                emitAuditEvent(
                    caseId,
                    mandateId,
                    actorId,
                    "AGENT",
                    "RECORD_ASSET_OWNERSHIP",
                    financierOwned ? "ALLOWED" : "DENIED",
                    savedCase.getShariaRuleVersion(),
                    fapiInteractionId,
                    validTraceparent
                );
                return savedCase;
            }
        );
    }

    @Transactional(noRollbackFor = MurabahaStateConflictException.class)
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
        if (killSwitchService != null) {
            killSwitchService.assertAgentAllowed(actorId);
        }
        String fp = IdempotencyStore.fingerprint(
            "contract:" + actorId + "|" + caseId + "|" + mandateId + "|" + assetAcquisitionRef
        );
        return idempotencyStore.executeScoped(
            "murabaha:contract:" + actorId,
            idempotencyKey,
            fp,
            MurabahaFinancingCase.class,
            () -> {
                MurabahaFinancingCase financingCase = requireCaseForUpdate(caseId);
                AgentMandate mandate = requireCaseMandateForUpdate(financingCase, mandateId, actorId);
                Instant now = clock.instant();
                mandate.authorize(
                    "msf:murabaha:contract",
                    financingCase.getCustomerId(),
                    financingCase.getAssetCategory(),
                    0L,
                    financingCase.getCurrency(),
                    now
                );

                if (meterRegistry != null) {
                    meterRegistry.counter("msf.murabaha.asset_ownership.checks").increment();
                }
                try {
                    financingCase.prepareContract(
                        assetAcquisitionRef,
                        assetOwnershipProperties.isEnabled(),
                        assetOwnershipProperties.isRequirePriorStep(),
                        now
                    );
                } catch (MurabahaStateConflictException ex) {
                    if (meterRegistry != null) {
                        meterRegistry.counter("msf.murabaha.asset_ownership.denied", "code", ex.getCode()).increment();
                    }
                    emitAuditEvent(
                        caseId, mandateId, actorId, "AGENT", "PREPARE_CONTRACT",
                        "DENIED", financingCase.getShariaRuleVersion(), fapiInteractionId, validTraceparent
                    );
                    throw ex;
                }
                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);

                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("caseId", caseId);
                payload.put("mandateId", mandateId);
                payload.put("assetAcquisitionRef", savedCase.getAssetAcquisitionRef());
                payload.put("costPriceMinor", savedCase.getCostPriceMinor());
                payload.put("markupMinor", savedCase.getMarkupMinor());
                payload.put("totalSaleMinor", savedCase.getTotalSaleMinor());
                payload.put("currency", savedCase.getCurrency());
                payload.put("awaitingHumanSignature", true);

                emitConfirmedEvent("evt.msf.murabaha.contract-prepared.v1", caseId, mandateId, validTraceparent, payload);
                emitAuditEvent(
                    caseId, mandateId, actorId, "AGENT", "PREPARE_CONTRACT",
                    "ALLOWED", savedCase.getShariaRuleVersion(), fapiInteractionId, validTraceparent
                );
                return savedCase;
            }
        );
    }

    @Transactional(noRollbackFor = {MurabahaStateConflictException.class, ShariaComplianceException.class})
    public MurabahaFinancingCase amendMarkup(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String caseId,
        String mandateId,
        long newMarkupMinor
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        if (killSwitchService != null) {
            killSwitchService.assertAgentAllowed(actorId);
        }
        String fp = IdempotencyStore.fingerprint(
            "markup:" + actorId + "|" + caseId + "|" + mandateId + "|" + newMarkupMinor
        );
        return idempotencyStore.executeScoped(
            "murabaha:markup:" + actorId,
            idempotencyKey,
            fp,
            MurabahaFinancingCase.class,
            () -> {
                MurabahaFinancingCase financingCase = requireCaseForUpdate(caseId);
                AgentMandate mandate = requireCaseMandateForUpdate(financingCase, mandateId, actorId);
                Instant now = clock.instant();
                mandate.authorize(
                    "msf:murabaha:contract",
                    financingCase.getCustomerId(),
                    financingCase.getAssetCategory(),
                    0L,
                    financingCase.getCurrency(),
                    now
                );

                MurabahaCaseStatus preAmendStatus = financingCase.getStatus();
                try {
                    financingCase.assertPreSignatureMarkupAmendable();
                } catch (MurabahaStateConflictException ex) {
                    emitAuditEvent(
                        caseId, mandateId, actorId, "AGENT", "AMEND_MARKUP",
                        "DENIED", financingCase.getShariaRuleVersion(), fapiInteractionId, validTraceparent
                    );
                    throw ex;
                }

                if (newMarkupMinor < 0) {
                    throw new IllegalArgumentException("newMarkupMinor must be non-negative");
                }

                if (preAmendStatus == MurabahaCaseStatus.SHARIA_APPROVED
                    || preAmendStatus == MurabahaCaseStatus.PENDING_HUMAN_SIGNATURE) {
                    ShariaBoardRuleSet ruleSet = ruleCatalog.findByVersion(financingCase.getShariaRuleVersion())
                        .orElseThrow(() -> new ShariaComplianceException(
                            "Unknown Sharia board rule version: " + financingCase.getShariaRuleVersion()
                        ));
                    ShariaScreeningResult screening = ruleSet.evaluate(
                        financingCase.getAssetCategory(),
                        financingCase.getAssetDescription(),
                        financingCase.getCostPriceMinor(),
                        newMarkupMinor,
                        true,
                        true,
                        now
                    );
                    if (!screening.approved()) {
                        emitAuditEvent(
                            caseId, mandateId, actorId, "AGENT", "AMEND_MARKUP",
                            "DENIED", financingCase.getShariaRuleVersion(), fapiInteractionId, validTraceparent
                        );
                        throw new ShariaComplianceException(String.join("; ", screening.reasons()));
                    }
                }

                long existingMarkupMinor = financingCase.getMarkupMinor();
                if (newMarkupMinor > existingMarkupMinor) {
                    long deltaMinor = Math.subtractExact(newMarkupMinor, existingMarkupMinor);
                    long candidateTotalSaleMinor = Math.addExact(financingCase.getCostPriceMinor(), newMarkupMinor);
                    mandate.authorizeAndRecordIncrease(
                        "msf:murabaha:contract",
                        financingCase.getCustomerId(),
                        financingCase.getAssetCategory(),
                        candidateTotalSaleMinor,
                        deltaMinor,
                        financingCase.getCurrency(),
                        now
                    );
                    mandateRepository.save(mandate);
                }

                long previousMarkupMinor = financingCase.amendMarkup(newMarkupMinor, now);
                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("caseId", caseId);
                payload.put("mandateId", mandateId);
                payload.put("previousMarkupMinor", previousMarkupMinor);
                payload.put("newMarkupMinor", savedCase.getMarkupMinor());
                payload.put("totalSaleMinor", savedCase.getTotalSaleMinor());
                payload.put("currency", savedCase.getCurrency());
                payload.put("amendmentCount", savedCase.getMarkupAmendmentCount());
                payload.put("amendedAt", now.toString());

                emitConfirmedEvent("evt.msf.murabaha.markup-amended.v1", caseId, mandateId, validTraceparent, payload);
                emitAuditEvent(
                    caseId, mandateId, actorId, "AGENT", "AMEND_MARKUP",
                    "ALLOWED", savedCase.getShariaRuleVersion(), fapiInteractionId, validTraceparent
                );
                return savedCase;
            }
        );
    }

    @Transactional
    public MurabahaFinancingCase signContract(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String authenticatedSignerId,
        String caseId,
        String humanSignerId,
        String signatureReference,
        boolean approved
    ) {
        if (!Objects.equals(authenticatedSignerId, humanSignerId)) {
            throw new MandateViolationException("Authenticated signer principal does not match humanSignerId");
        }
        String validTraceparent = resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint(
            "sign:" + authenticatedSignerId + "|" + caseId + "|" + humanSignerId + "|"
                + signatureReference + "|" + approved
        );
        return idempotencyStore.executeScoped(
            "murabaha:sign:" + authenticatedSignerId,
            idempotencyKey,
            fp,
            MurabahaFinancingCase.class,
            () -> {
                MurabahaFinancingCase financingCase = requireCaseForUpdate(caseId);
                AgentMandate mandate = mandateRepository.findById(financingCase.getMandateId())
                    .orElseThrow(() -> new MandateViolationException(
                        "Mandate not found: " + financingCase.getMandateId()
                    ));
                if (Objects.equals(authenticatedSignerId, mandate.getAgentId())) {
                    throw new MandateViolationException(
                        "Dual-control violation: originating agent cannot sign its own Murabaha contract"
                    );
                }

                Instant now = clock.instant();
                financingCase.recordHumanSignature(authenticatedSignerId, signatureReference, approved, now);
                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);

                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("caseId", caseId);
                payload.put("mandateId", savedCase.getMandateId());
                payload.put("humanSignerId", authenticatedSignerId);
                payload.put("signatureReference", signatureReference);
                payload.put("approved", approved);
                payload.put("signedAt", now.toString());

                emitConfirmedEvent(
                    "evt.msf.murabaha.contract-signed.v1",
                    caseId,
                    savedCase.getMandateId(),
                    validTraceparent,
                    payload
                );
                emitAuditEvent(
                    caseId,
                    savedCase.getMandateId(),
                    authenticatedSignerId,
                    "HUMAN_SIGNER",
                    "HITL_SIGNATURE",
                    approved ? "ALLOWED" : "DENIED",
                    savedCase.getShariaRuleVersion(),
                    fapiInteractionId,
                    validTraceparent
                );
                return savedCase;
            }
        );
    }

    @Transactional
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
        if (killSwitchService != null) {
            killSwitchService.assertAgentAllowed(actorId);
        }
        String fp = IdempotencyStore.fingerprint(
            "schedule:" + actorId + "|" + caseId + "|" + mandateId + "|" + firstDueDate
        );
        return idempotencyStore.executeScoped(
            "murabaha:schedule:" + actorId,
            idempotencyKey,
            fp,
            MurabahaFinancingCase.class,
            () -> {
                MurabahaFinancingCase financingCase = requireCaseForUpdate(caseId);
                AgentMandate mandate = requireCaseMandateForUpdate(financingCase, mandateId, actorId);
                boolean postSignScheduleAfterRevoke = mandate.isRevoked()
                    && financingCase.getStatus() == MurabahaCaseStatus.CONTRACT_SIGNED
                    && financingCase.isHumanSignatureRecorded();
                if (!postSignScheduleAfterRevoke) {
                    mandate.authorize(
                        "msf:murabaha:schedule",
                        financingCase.getCustomerId(),
                        financingCase.getAssetCategory(),
                        0L,
                        financingCase.getCurrency(),
                        clock.instant()
                    );
                }

                List<MurabahaInstallment> schedule = financingCase.generateSchedule(firstDueDate);
                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);

                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("caseId", caseId);
                payload.put("mandateId", mandateId);
                payload.put("totalSaleMinor", savedCase.getTotalSaleMinor());
                payload.put("currency", savedCase.getCurrency());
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
                    "ALLOWED", savedCase.getShariaRuleVersion(), fapiInteractionId, validTraceparent
                );
                return savedCase;
            }
        );
    }

    @Transactional
    public InstallmentPaymentResult payInstallment(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String caseId,
        int installmentNumber,
        int daysLate
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        if (killSwitchService != null) {
            killSwitchService.assertAgentAllowed(actorId);
        }
        String fp = IdempotencyStore.fingerprint(
            "pay:" + actorId + "|" + caseId + "|" + installmentNumber + "|" + daysLate
        );
        return idempotencyStore.executeScoped(
            "murabaha:pay:" + actorId,
            idempotencyKey,
            fp,
            InstallmentPaymentResult.class,
            () -> {
                MurabahaFinancingCase financingCase = requireCaseForUpdate(caseId);
                AgentMandate mandate = mandateRepository.findById(financingCase.getMandateId())
                    .orElseThrow(() -> new MandateViolationException("Mandate not found: " + financingCase.getMandateId()));
                assertAuthorizedCustomerOrSigner(financingCase, mandate, actorId, "pay instalment");

                Instant now = clock.instant();
                MurabahaFinancingCase.PaidInstallmentOutcome paid = financingCase.payInstallment(
                    installmentNumber,
                    daysLate,
                    now
                );
                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);
                String paymentId = "pay-" + UUID.randomUUID().toString().substring(0, 12);
                if (repaymentLedger != null) {
                    repaymentLedger.recordPayment(
                        paymentId,
                        caseId,
                        savedCase.getCustomerId(),
                        installmentNumber,
                        paid.amountDueMinor(),
                        paid.amountPaidMinor(),
                        daysLate,
                        paid.lateChargeMinor(),
                        paid.charityDonationMinor(),
                        0L,
                        0L,
                        savedCase.getCurrency(),
                        idempotencyKey,
                        now
                    );
                }

                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("paymentId", paymentId);
                payload.put("caseId", caseId);
                payload.put("mandateId", savedCase.getMandateId());
                payload.put("installmentNumber", installmentNumber);
                payload.put("amountDueMinor", paid.amountDueMinor());
                payload.put("amountPaidMinor", paid.amountPaidMinor());
                payload.put("charityDonationMinor", paid.charityDonationMinor());
                payload.put("servicerIncomeMinor", 0L);
                payload.put("interestAccruedMinor", 0L);
                payload.put("outstandingBalanceMinor", savedCase.getOutstandingBalanceMinor());
                payload.put("currency", savedCase.getCurrency());
                payload.put("paidAt", now.toString());

                emitConfirmedEvent(
                    "evt.msf.murabaha.instalment-paid.v1",
                    caseId,
                    savedCase.getMandateId(),
                    validTraceparent,
                    payload
                );
                emitAuditEvent(
                    caseId,
                    savedCase.getMandateId(),
                    actorId,
                    "CUSTOMER",
                    "REPAY_INSTALMENT",
                    paid.charityDonationMinor() > 0L ? "CHARITY_SEGREGATED" : "PAID",
                    savedCase.getShariaRuleVersion(),
                    fapiInteractionId,
                    validTraceparent
                );

                return new InstallmentPaymentResult(
                    caseId,
                    paymentId,
                    installmentNumber,
                    savedCase.getStatus(),
                    paid.amountDueMinor(),
                    paid.amountPaidMinor(),
                    daysLate,
                    paid.lateChargeMinor(),
                    paid.charityDonationMinor(),
                    0L,
                    0L,
                    savedCase.getOutstandingBalanceMinor(),
                    savedCase.getCurrency(),
                    now
                );
            }
        );
    }

    private static final String PROFIT_RATE_DISCLOSURE_SCOPE_PREFIX = "msf:profit-disc:";
    private static final int MAX_IDEMPOTENCY_SCOPE_LENGTH = 64;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    /**
     * Builds a deterministic idempotency scope bounded to the durable store's 64-character column limit
     * so long institutional or UUID actor identifiers never overflow persistence (MSF-71).
     */
    public static String profitRateDisclosureIdempotencyScope(String actorId) {
        if (actorId == null || actorId.isBlank()) {
            throw new IllegalArgumentException("actorId must not be blank");
        }
        String trimmed = actorId.trim();
        String direct = PROFIT_RATE_DISCLOSURE_SCOPE_PREFIX + trimmed;
        if (direct.length() <= MAX_IDEMPOTENCY_SCOPE_LENGTH) {
            return direct;
        }
        String hashPrefix = PROFIT_RATE_DISCLOSURE_SCOPE_PREFIX + "h:";
        return hashPrefix + IdempotencyStore.fingerprint(trimmed)
            .substring(0, MAX_IDEMPOTENCY_SCOPE_LENGTH - hashPrefix.length());
    }

    @Transactional
    public ProfitRateDisclosureResult discloseProfitRate(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String caseId
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        String idempotencyScope = profitRateDisclosureIdempotencyScope(actorId);
        String normalizedActorId = actorId.trim();
        if (caseId == null || caseId.isBlank()) {
            throw new IllegalArgumentException("caseId must not be blank");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key must not be blank");
        }
        String normalizedIdempotencyKey = idempotencyKey.trim();
        if (normalizedIdempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException(
                "Idempotency-Key must not exceed " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters"
            );
        }
        String normalizedCaseId = caseId.trim();
        if (killSwitchService != null) {
            try {
                killSwitchService.assertAgentAllowed(normalizedActorId);
            } catch (AgentKillSwitchEngagedException ex) {
                recordDurableDeniedDisclosureAudit(
                    normalizedCaseId,
                    "kill-switch",
                    normalizedActorId,
                    "AGENT",
                    "unknown",
                    "agent_kill_switch_engaged",
                    ex.getMessage(),
                    fapiInteractionId,
                    validTraceparent
                );
                throw ex;
            }
        }
        String fp = IdempotencyStore.fingerprint(
            "profit-rate-disclosure:" + normalizedActorId + "|" + normalizedCaseId
        );
        return idempotencyStore.executeScoped(
            idempotencyScope,
            normalizedIdempotencyKey,
            fp,
            ProfitRateDisclosureResult.class,
            () -> {
                MurabahaFinancingCase financingCase = requireCaseForUpdate(normalizedCaseId);
                Instant now = clock.instant();
                boolean isCustomer = Objects.equals(normalizedActorId, financingCase.getCustomerId());
                AgentMandate mandate = (isCustomer
                    ? mandateRepository.findById(financingCase.getMandateId())
                    : mandateRepository.findByIdForUpdate(financingCase.getMandateId()))
                    .orElseThrow(() -> new MandateViolationException("Mandate not found: " + financingCase.getMandateId()));
                boolean isMandateAgent = Objects.equals(normalizedActorId, mandate.getAgentId());
                if (!isCustomer && !isMandateAgent) {
                    recordDurableDeniedDisclosureAudit(
                        normalizedCaseId,
                        financingCase.getMandateId(),
                        normalizedActorId,
                        "AGENT",
                        financingCase.getShariaRuleVersion(),
                        "unauthorized_caller",
                        "Caller is not authorized to disclose profit rate for case: " + normalizedCaseId,
                        fapiInteractionId,
                        validTraceparent
                    );
                    throw new MandateViolationException(
                        "Caller is not authorized to disclose profit rate for case: " + normalizedCaseId
                    );
                }
                if (!isCustomer) {
                    if (mandate.isRevoked()) {
                        recordDurableDeniedDisclosureAudit(
                            normalizedCaseId,
                            financingCase.getMandateId(),
                            normalizedActorId,
                            "AGENT",
                            financingCase.getShariaRuleVersion(),
                            "mandate_revoked",
                            "Mandate has been revoked: " + mandate.getMandateId(),
                            fapiInteractionId,
                            validTraceparent
                        );
                        throw new MandateViolationException(
                            "Mandate has been revoked: " + mandate.getMandateId()
                        );
                    }
                    if (now.isAfter(mandate.getExpiresAt())) {
                        recordDurableDeniedDisclosureAudit(
                            normalizedCaseId,
                            financingCase.getMandateId(),
                            normalizedActorId,
                            "AGENT",
                            financingCase.getShariaRuleVersion(),
                            "mandate_expired",
                            "Mandate expired at " + mandate.getExpiresAt(),
                            fapiInteractionId,
                            validTraceparent
                        );
                        throw new MandateViolationException(
                            "Mandate expired at " + mandate.getExpiresAt()
                        );
                    }
                    try {
                        mandate.authorize(
                            "msf:murabaha:contract",
                            financingCase.getCustomerId(),
                            financingCase.getAssetCategory(),
                            0L,
                            financingCase.getCurrency(),
                            now
                        );
                    } catch (MandateViolationException ex) {
                        recordDurableDeniedDisclosureAudit(
                            normalizedCaseId,
                            financingCase.getMandateId(),
                            normalizedActorId,
                            "AGENT",
                            financingCase.getShariaRuleVersion(),
                            "mandate_policy_violation",
                            ex.getMessage(),
                            fapiInteractionId,
                            validTraceparent
                        );
                        throw ex;
                    }
                }
                String actorType = isCustomer ? "CUSTOMER" : "AGENT";

                MurabahaFinancingCase.ProfitRateDisclosure disclosure;
                try {
                    disclosure = financingCase.discloseProfitRate(ruleCatalog, true, now);
                } catch (MurabahaStateConflictException ex) {
                    recordDurableDeniedDisclosureAudit(
                        normalizedCaseId,
                        financingCase.getMandateId(),
                        normalizedActorId,
                        actorType,
                        financingCase.getShariaRuleVersion(),
                        ex.getCode(),
                        ex.getMessage(),
                        fapiInteractionId,
                        validTraceparent
                    );
                    throw ex;
                } catch (ShariaComplianceException ex) {
                    recordDurableDeniedDisclosureAudit(
                        normalizedCaseId,
                        financingCase.getMandateId(),
                        normalizedActorId,
                        actorType,
                        financingCase.getShariaRuleVersion(),
                        "sharia_compliance_rejected",
                        ex.getMessage(),
                        fapiInteractionId,
                        validTraceparent
                    );
                    throw ex;
                }

                String disclosureId = "disc-" + UUID.randomUUID().toString().substring(0, 12);
                if (profitRateDisclosureRepository != null) {
                    ProfitRateDisclosureJpaEntity existing = profitRateDisclosureRepository.findByCaseId(normalizedCaseId)
                        .orElse(null);
                    if (existing != null) {
                        if (!Objects.equals(existing.getDisclosureDigest(), disclosure.disclosureDigest())) {
                            recordDurableDeniedDisclosureAudit(
                                normalizedCaseId,
                                financingCase.getMandateId(),
                                normalizedActorId,
                                actorType,
                                financingCase.getShariaRuleVersion(),
                                "profit_rate_disclosure_immutable",
                                "Murabaha profit-rate disclosure is immutable once recorded for case: " + normalizedCaseId,
                                fapiInteractionId,
                                validTraceparent
                            );
                            throw new MurabahaStateConflictException(
                                "profit_rate_disclosure_immutable",
                                "Murabaha profit-rate disclosure is immutable once recorded for case: " + normalizedCaseId
                            );
                        }
                        disclosureId = existing.getDisclosureId();
                        existing.recordReaffirmation(now);
                        profitRateDisclosureRepository.saveAndFlush(existing);
                    } else {
                        ProfitRateDisclosureJpaEntity created = new ProfitRateDisclosureJpaEntity(
                            disclosureId,
                            normalizedCaseId,
                            disclosure.costPriceMinor(),
                            disclosure.markupMinor(),
                            disclosure.totalSaleMinor(),
                            disclosure.profitRateBps(),
                            disclosure.currency(),
                            disclosure.shariaRuleVersion(),
                            disclosure.assetOwnershipVerified(),
                            disclosure.disclosureDigest(),
                            now
                        );
                        profitRateDisclosureRepository.saveAndFlush(created);
                    }
                }
                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);

                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("disclosureId", disclosureId);
                payload.put("caseId", normalizedCaseId);
                payload.put("mandateId", savedCase.getMandateId());
                payload.put("costPriceMinor", disclosure.costPriceMinor());
                payload.put("markupMinor", disclosure.markupMinor());
                payload.put("totalSaleMinor", disclosure.totalSaleMinor());
                payload.put("profitRateBps", disclosure.profitRateBps());
                payload.put("currency", disclosure.currency());
                payload.put("shariaRuleVersion", disclosure.shariaRuleVersion());
                payload.put("assetOwnershipVerified", disclosure.assetOwnershipVerified());
                payload.put("immutableBeforeAcceptance", disclosure.immutableBeforeAcceptance());
                payload.put("interestAccruedMinor", 0L);
                payload.put("disclosureDigest", disclosure.disclosureDigest());
                payload.put("disclosedAt", now.toString());

                emitConfirmedEvent(
                    "evt.msf.murabaha.profit-rate-disclosed.v1",
                    normalizedCaseId,
                    savedCase.getMandateId(),
                    validTraceparent,
                    payload
                );
                emitAuditEvent(
                    normalizedCaseId,
                    savedCase.getMandateId(),
                    normalizedActorId,
                    actorType,
                    "DISCLOSE_PROFIT_RATE",
                    "ALLOWED",
                    savedCase.getShariaRuleVersion(),
                    fapiInteractionId,
                    validTraceparent
                );

                return new ProfitRateDisclosureResult(
                    disclosureId,
                    normalizedCaseId,
                    disclosure.costPriceMinor(),
                    disclosure.markupMinor(),
                    disclosure.totalSaleMinor(),
                    disclosure.profitRateBps(),
                    disclosure.currency(),
                    disclosure.shariaRuleVersion(),
                    disclosure.assetOwnershipVerified(),
                    disclosure.immutableBeforeAcceptance(),
                    disclosure.disclosureDigest(),
                    now
                );
            }
        );
    }

    private void recordDurableDeniedDisclosureAudit(
        String caseId,
        String mandateId,
        String actorId,
        String actorType,
        String shariaRuleVersion,
        String rejectionCode,
        String reason,
        String fapiInteractionId,
        String traceparent
    ) {
        if (!observabilityProperties.isEnabled()) {
            return;
        }
        boolean redact = observabilityProperties.isRedactSecrets();
        String safeActorId = redact ? SecretRedactor.redact(actorId) : actorId;
        String safeRuleVersion = redact ? SecretRedactor.redact(shariaRuleVersion) : shariaRuleVersion;
        String safeFapiId = redact ? SecretRedactor.redact(fapiInteractionId) : fapiInteractionId;
        String safeReason = redact ? SecretRedactor.redact(reason) : reason;

        if (observationRegistry != null) {
            Observation.createNotStarted("msf.murabaha.journey", observationRegistry)
                .lowCardinalityKeyValue("decision.stage", "DISCLOSE_PROFIT_RATE")
                .lowCardinalityKeyValue("outcome", AuditService.OUTCOME_DENIED)
                .highCardinalityKeyValue("agent.id", safeActorId == null ? "" : safeActorId)
                .highCardinalityKeyValue("mandate.id", mandateId == null ? "" : mandateId)
                .highCardinalityKeyValue("traceparent", traceparent == null ? "" : traceparent)
                .observe(() -> {});
        }
        if (auditService == null) {
            return;
        }

        Map<String, Object> traceAttributes = new LinkedHashMap<>();
        traceAttributes.put("agent.id", safeActorId);
        traceAttributes.put("mandate.id", mandateId);

        Map<String, Object> extraFields = new LinkedHashMap<>();
        extraFields.put("shariaRuleVersion", safeRuleVersion);
        extraFields.put("decisionStage", "DISCLOSE_PROFIT_RATE");
        extraFields.put("actorType", actorType);
        extraFields.put("mandateId", mandateId);
        extraFields.put("rejectionCode", rejectionCode);
        extraFields.put("traceAttributes", traceAttributes);

        auditService.recordDeniedJourneyAuditTrace(
            "DISCLOSE_PROFIT_RATE",
            caseId,
            safeActorId,
            safeFapiId,
            traceparent,
            "Murabaha stage DISCLOSE_PROFIT_RATE [DENIED]: " + safeReason,
            extraFields
        );
    }

    public record ProfitRateDisclosureResult(
        String disclosureId,
        String caseId,
        long costPriceMinor,
        long markupMinor,
        long totalSaleMinor,
        long profitRateBps,
        String currency,
        String shariaRuleVersion,
        boolean assetOwnershipVerified,
        boolean immutableBeforeAcceptance,
        String disclosureDigest,
        Instant disclosedAt
    ) {}

    @Transactional
    public EarlySettlementResult settleEarly(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String actorId,
        String caseId,
        String ruleVersion
    ) {
        String validTraceparent = resolveTraceparent(traceparent);
        if (killSwitchService != null) {
            killSwitchService.assertAgentAllowed(actorId);
        }
        String effectiveRule = (ruleVersion == null || ruleVersion.isBlank()) ? "SB-MUR-2026.1" : ruleVersion;
        String fp = IdempotencyStore.fingerprint(
            "settle:" + actorId + "|" + caseId + "|" + effectiveRule
        );
        return idempotencyStore.executeScoped(
            "murabaha:settle:" + actorId,
            idempotencyKey,
            fp,
            EarlySettlementResult.class,
            () -> {
                MurabahaFinancingCase financingCase = requireCaseForUpdate(caseId);
                AgentMandate mandate = mandateRepository.findById(financingCase.getMandateId())
                    .orElseThrow(() -> new MandateViolationException("Mandate not found: " + financingCase.getMandateId()));
                assertAuthorizedCustomerOrSigner(financingCase, mandate, actorId, "settle case");

                Instant now = clock.instant();
                long settlementAmountMinor = financingCase.settleEarly(ruleCatalog, effectiveRule, now);
                MurabahaFinancingCase savedCase = caseRepository.save(financingCase);

                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("caseId", caseId);
                payload.put("mandateId", savedCase.getMandateId());
                payload.put("settlementAmountMinor", settlementAmountMinor);
                payload.put("earlySettlementPenaltyMinor", 0L);
                payload.put("outstandingBalanceMinor", 0L);
                payload.put("currency", savedCase.getCurrency());
                payload.put("settledAt", now.toString());

                emitConfirmedEvent(
                    "evt.msf.murabaha.case-settled.v1",
                    caseId,
                    savedCase.getMandateId(),
                    validTraceparent,
                    payload
                );
                emitAuditEvent(
                    caseId,
                    savedCase.getMandateId(),
                    actorId,
                    "CUSTOMER",
                    "EARLY_SETTLEMENT",
                    "SETTLED",
                    savedCase.getShariaRuleVersion(),
                    fapiInteractionId,
                    validTraceparent
                );

                return new EarlySettlementResult(
                    caseId,
                    savedCase.getStatus(),
                    settlementAmountMinor,
                    0L,
                    0L,
                    savedCase.getCurrency(),
                    now
                );
            }
        );
    }

    @Transactional(readOnly = true)
    public MurabahaFinancingCase getCase(String caseId, String principalId, boolean shariaAuditor) {
        return getCase(caseId, principalId, shariaAuditor, false);
    }

    @Transactional(readOnly = true)
    public MurabahaFinancingCase getCase(
        String caseId,
        String principalId,
        boolean shariaAuditor,
        boolean msfCustomer
    ) {
        MurabahaFinancingCase financingCase = caseRepository.findById(caseId)
            .orElseThrow(() -> new MurabahaCaseNotFoundException("Murabaha case not found: " + caseId));
        if (shariaAuditor) {
            return financingCase;
        }
        AgentMandate mandate = mandateRepository.findById(financingCase.getMandateId())
            .orElseThrow(() -> new MandateViolationException("Mandate not found: " + financingCase.getMandateId()));
        boolean isOwnerAgent = Objects.equals(principalId, mandate.getAgentId());
        boolean isSigner = financingCase.getHumanSignerId() != null
            && Objects.equals(principalId, financingCase.getHumanSignerId());
        boolean isCustomer = msfCustomer && Objects.equals(principalId, financingCase.getCustomerId());
        if (!isOwnerAgent && !isSigner && !isCustomer) {
            throw new MandateViolationException("Caller is not authorized to access case: " + caseId);
        }
        return financingCase;
    }

    @Transactional(readOnly = true)
    public List<MurabahaOutboxEvent> getOutboxEvents(String caseId, String principalId, boolean shariaAuditor) {
        return getOutboxEvents(caseId, principalId, shariaAuditor, false);
    }

    @Transactional(readOnly = true)
    public List<MurabahaOutboxEvent> getOutboxEvents(
        String caseId,
        String principalId,
        boolean shariaAuditor,
        boolean msfCustomer
    ) {
        if (caseId != null && !caseId.isBlank()) {
            getCase(caseId, principalId, shariaAuditor, msfCustomer);
            return outboxPublisher.findByCaseId(caseId);
        }
        if (shariaAuditor) {
            return outboxPublisher.findAll();
        }
        List<String> ownedMandates = mandateRepository.findMandateIdsByAgentId(principalId);
        return outboxPublisher.findByMandateIds(ownedMandates);
    }

    public record InstallmentPaymentResult(
        String caseId,
        String paymentId,
        int installmentNumber,
        MurabahaCaseStatus status,
        long amountDueMinor,
        long amountPaidMinor,
        int daysLate,
        long lateChargeMinor,
        long charityDonationMinor,
        long servicerIncomeMinor,
        long interestAccruedMinor,
        long outstandingBalanceMinor,
        String currency,
        Instant paidAt
    ) {}

    public record EarlySettlementResult(
        String caseId,
        MurabahaCaseStatus status,
        long settlementAmountMinor,
        long earlySettlementPenaltyMinor,
        long outstandingBalanceMinor,
        String currency,
        Instant settledAt
    ) {}

    private AgentMandate findMandateOrThrowNotFound(String mandateId) {
        return mandateRepository.findById(mandateId)
            .orElseThrow(() -> new MurabahaCaseNotFoundException("Mandate not found: " + mandateId));
    }

    private MurabahaFinancingCase requireCaseForUpdate(String caseId) {
        return caseRepository.findByIdForUpdate(caseId)
            .orElseThrow(() -> new MurabahaCaseNotFoundException("Murabaha case not found: " + caseId));
    }

    private AgentMandate requireOwnedMandateForUpdate(String mandateId, String actorId) {
        AgentMandate mandate = mandateRepository.findByIdForUpdate(mandateId)
            .orElseThrow(() -> new MandateViolationException("Mandate not found: " + mandateId));
        if (!Objects.equals(actorId, mandate.getAgentId())) {
            throw new MandateViolationException("Caller principal does not own mandate: " + mandateId);
        }
        return mandate;
    }

    private AgentMandate requireCaseMandateForUpdate(
        MurabahaFinancingCase financingCase,
        String mandateId,
        String actorId
    ) {
        if (!Objects.equals(financingCase.getMandateId(), mandateId)) {
            throw new MandateViolationException(
                "Case " + financingCase.getCaseId() + " does not belong to mandate: " + mandateId
            );
        }
        return requireOwnedMandateForUpdate(mandateId, actorId);
    }

    private void assertAuthorizedCustomerOrSigner(
        MurabahaFinancingCase financingCase,
        AgentMandate mandate,
        String actorId,
        String action
    ) {
        if (Objects.equals(actorId, mandate.getAgentId())) {
            throw new MandateViolationException(
                "Originating agent cannot " + action + ": " + financingCase.getCaseId()
            );
        }
        if (!financingCase.isHumanSignatureRecorded()) {
            throw new MurabahaStateConflictException(
                "hitl_signature_required",
                "Cannot " + action + " before human signature is recorded for case: " + financingCase.getCaseId()
            );
        }
        boolean isCaseCustomer = Objects.equals(actorId, financingCase.getCustomerId());
        boolean isCaseSigner = financingCase.getHumanSignerId() != null
            && Objects.equals(actorId, financingCase.getHumanSignerId());
        if (!isCaseCustomer && !isCaseSigner) {
            throw new MandateViolationException(
                "Caller is not authorized to " + action + " case: " + financingCase.getCaseId()
            );
        }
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
        boolean redact = observabilityProperties.isRedactSecrets();
        String safeActorId = redact ? SecretRedactor.redact(actorId) : actorId;
        String safeRuleVersion = redact ? SecretRedactor.redact(shariaRuleVersion) : shariaRuleVersion;
        String safeFapiId = redact ? SecretRedactor.redact(fapiInteractionId) : fapiInteractionId;

        Map<String, Object> auditPayload = new LinkedHashMap<>();
        auditPayload.put("caseId", caseId);
        auditPayload.put("mandateId", mandateId);
        auditPayload.put("actorId", safeActorId);
        auditPayload.put("actorType", actorType);
        auditPayload.put("decisionStage", decisionStage);
        auditPayload.put("outcome", outcome);
        auditPayload.put("shariaRuleVersion", safeRuleVersion);
        auditPayload.put("fapiInteractionId", safeFapiId);
        auditPayload.put("occurredAt", clock.instant().toString());
        emitConfirmedEvent("evt.msf.murabaha.audit.v1", caseId, mandateId, traceparent, auditPayload);

        if (!observabilityProperties.isEnabled()) {
            return;
        }
        if (observationRegistry != null) {
            Observation.createNotStarted("msf.murabaha.journey", observationRegistry)
                .lowCardinalityKeyValue("decision.stage", decisionStage)
                .lowCardinalityKeyValue("outcome", outcome)
                .highCardinalityKeyValue("agent.id", safeActorId == null ? "" : safeActorId)
                .highCardinalityKeyValue("mandate.id", mandateId == null ? "" : mandateId)
                .highCardinalityKeyValue("traceparent", traceparent == null ? "" : traceparent)
                .observe(() -> {});
        }
        if (auditService != null) {
            Map<String, Object> traceAttributes = new LinkedHashMap<>();
            traceAttributes.put("agent.id", safeActorId);
            traceAttributes.put("mandate.id", mandateId);

            Map<String, Object> extraFields = new LinkedHashMap<>();
            extraFields.put("shariaRuleVersion", safeRuleVersion);
            extraFields.put("decisionStage", decisionStage);
            extraFields.put("actorType", actorType);
            extraFields.put("mandateId", mandateId);
            extraFields.put("traceAttributes", traceAttributes);

            auditService.recordJourneyAuditTrace(
                decisionStage,
                caseId,
                safeActorId,
                safeFapiId,
                traceparent,
                outcome,
                "Murabaha stage " + decisionStage + " [" + outcome + "]",
                extraFields
            );
        }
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
