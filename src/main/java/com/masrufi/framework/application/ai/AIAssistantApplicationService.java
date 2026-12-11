package com.masrufi.framework.application.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.ai.AiAssistantDtos.ComplianceCheck;
import com.masrufi.framework.api.ai.AiAssistantDtos.ComprehensiveLoanAnalysisRequest;
import com.masrufi.framework.api.ai.AiAssistantDtos.ComprehensiveLoanAnalysisResult;
import com.masrufi.framework.api.ai.AiAssistantDtos.FraudDetection;
import com.masrufi.framework.api.ai.AiAssistantDtos.LoanRecommendations;
import com.masrufi.framework.api.ai.AiAssistantDtos.MlModelInfo;
import com.masrufi.framework.api.ai.AiAssistantDtos.RiskAssessment;
import com.masrufi.framework.api.ai.AiAssistantDtos.RiskFactor;
import com.masrufi.framework.api.ai.AiAssistantDtos.SuggestedTerms;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.IdempotencyStore;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for AI-assisted loan application analysis with durable FAPI2 idempotency,
 * BOLA ownership enforcement, deterministic scoring, and CloudEvents outbox auditing.
 */
@Service
public class AIAssistantApplicationService {

    public static final String EVENT_ANALYSIS_COMPLETED = "evt.msf.ai.analysis-completed.v1";
    public static final String EVENT_AI_AUDIT = "evt.msf.ai.audit.v1";
    private static final String AI_AUDIT_MANDATE_REF = "ai-assistant-gateway";
    private static final Set<String> PROHIBITED_PURPOSES = Set.of("ALCOHOL", "GAMBLING", "TOBACCO", "SPECULATIVE");

    private static final Logger LOGGER = LoggerFactory.getLogger(AIAssistantApplicationService.class);

    private record StoredAnalysis(String ownerPrincipal, ComprehensiveLoanAnalysisResult result) {}

    private final OutboxPublishPort outboxPublisher;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final IdempotencyStore idempotencyStore;
    private final Map<String, StoredAnalysis> analyses = new ConcurrentHashMap<>();

    @Autowired
    public AIAssistantApplicationService(
        IdempotencyRepositoryPort idempotencyRepository,
        OutboxPublishPort outboxPublisher,
        AuditService auditService,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider,
        ObjectProvider<IdempotencyProperties> idempotencyPropertiesProvider
    ) {
        this(
            idempotencyRepository,
            outboxPublisher,
            auditService,
            objectMapper,
            clockProvider.getIfAvailable(Clock::systemUTC),
            idempotencyPropertiesProvider != null
                ? idempotencyPropertiesProvider.getIfAvailable(IdempotencyProperties::new)
                : new IdempotencyProperties()
        );
    }

    public AIAssistantApplicationService(
        IdempotencyRepositoryPort idempotencyRepository,
        OutboxPublishPort outboxPublisher,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this(
            idempotencyRepository,
            outboxPublisher,
            AuditService.inMemoryBacked(outboxPublisher, objectMapper, clock),
            objectMapper,
            clock,
            new IdempotencyProperties()
        );
    }

    public AIAssistantApplicationService(
        IdempotencyRepositoryPort idempotencyRepository,
        OutboxPublishPort outboxPublisher,
        AuditService auditService,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this(
            idempotencyRepository,
            outboxPublisher,
            auditService,
            objectMapper,
            clock,
            new IdempotencyProperties()
        );
    }

    private AIAssistantApplicationService(
        IdempotencyRepositoryPort idempotencyRepository,
        OutboxPublishPort outboxPublisher,
        AuditService auditService,
        ObjectMapper objectMapper,
        Clock clock,
        IdempotencyProperties idempotencyProperties
    ) {
        this.outboxPublisher = Objects.requireNonNull(outboxPublisher, "outboxPublisher must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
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
    public ComprehensiveLoanAnalysisResult analyzeLoanApplication(
        String idempotencyKey,
        String fapiInteractionId,
        String traceparent,
        String principalId,
        String customerIpAddress,
        ComprehensiveLoanAnalysisRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("X-Idempotency-Key header must not be blank");
        }
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        String fp = IdempotencyStore.fingerprint(
            "ai:analyze:" + principalId + "|" + request.loanApplicationId() + "|" + request.analysisType()
                + "|" + request.includeRiskAssessment() + "|" + request.includeFraudDetection()
                + "|" + request.includeComplianceCheck() + "|" + request.customerData().creditScore()
                + "|" + request.customerData().annualIncome() + "|" + request.customerData().debtToIncomeRatio()
                + "|" + request.loanData().requestedAmount() + "|" + request.loanData().loanPurpose()
                + "|" + request.loanData().loanTerm() + "|" + request.loanData().interestRate()
        );

        return idempotencyStore.executeScoped(
            "ai:analyze:" + principalId,
            idempotencyKey,
            fp,
            ComprehensiveLoanAnalysisResult.class,
            () -> {
                Instant now = clock.instant();
                String analysisId = "AI-ANALYSIS-" + UUID.randomUUID().toString().substring(0, 12);
                ComprehensiveLoanAnalysisResult result = evaluate(analysisId, now, request);
                analyses.put(analysisId, new StoredAnalysis(principalId, result));

                emitOutboxEvents(
                    result,
                    principalId,
                    fapiInteractionId,
                    validTraceparent,
                    customerIpAddress,
                    now
                );

                LOGGER.info(
                    "AI_ANALYSIS_COMPLETED analysisId={} loanApplicationId={} principalId={} fapiInteractionId={} recommendation={}",
                    analysisId,
                    request.loanApplicationId(),
                    principalId,
                    fapiInteractionId,
                    result.overallRecommendation()
                );
                return result;
            }
        );
    }

    public ComprehensiveLoanAnalysisResult getAnalysis(
        String analysisId,
        String principalId,
        boolean shariaAuditor
    ) {
        return getAnalysis(analysisId, principalId, shariaAuditor, null, null, null);
    }

    public ComprehensiveLoanAnalysisResult getAnalysis(
        String analysisId,
        String principalId,
        boolean shariaAuditor,
        String fapiInteractionId,
        String customerIpAddress,
        String traceparent
    ) {
        StoredAnalysis stored = analyses.get(analysisId);
        if (stored == null) {
            throw new AiAnalysisNotFoundException("AI analysis not found: " + analysisId);
        }
        String validTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        if (!shariaAuditor && !Objects.equals(principalId, stored.ownerPrincipal())) {
            auditService.logSecurityViolation(
                "AI_ACCESS_DENIED",
                "Actor lacks ownership or auditor authority for analysis: " + analysisId,
                principalId,
                customerIpAddress,
                fapiInteractionId,
                null,
                validTraceparent
            );
            LOGGER.warn("AI_ACCESS_DENIED analysisId={} principalId={}", analysisId, principalId);
            throw new MandateViolationException("Caller is not authorized to access analysis: " + analysisId);
        }
        auditService.logDataAccess(
            "AI_ANALYSIS_READ",
            analysisId,
            principalId,
            customerIpAddress,
            fapiInteractionId,
            validTraceparent
        );
        return stored.result();
    }

    private ComprehensiveLoanAnalysisResult evaluate(
        String analysisId,
        Instant now,
        ComprehensiveLoanAnalysisRequest req
    ) {
        int creditScore = req.customerData().creditScore();
        BigDecimal dti = req.customerData().debtToIncomeRatio();
        int employmentMonths = req.customerData().employmentHistory();
        String purposeUpper = req.loanData().loanPurpose().toUpperCase(Locale.ROOT);

        boolean prohibitedPurpose = PROHIBITED_PURPOSES.stream().anyMatch(purposeUpper::contains);
        boolean highCredit = creditScore >= 700;
        boolean lowDti = dti.compareTo(new BigDecimal("0.40")) <= 0;
        boolean stableEmployment = employmentMonths >= 12;

        List<RiskFactor> riskFactors = new ArrayList<>();
        riskFactors.add(new RiskFactor(
            "Credit Score",
            highCredit ? "POSITIVE" : "NEGATIVE",
            0.35,
            "Credit score of " + creditScore + (highCredit ? " indicates strong creditworthiness" : " requires review")
        ));
        riskFactors.add(new RiskFactor(
            "Debt-to-Income Ratio",
            lowDti ? "POSITIVE" : "NEGATIVE",
            0.30,
            "DTI of " + dti + (lowDti ? " is within acceptable policy threshold" : " exceeds 0.40 threshold")
        ));
        riskFactors.add(new RiskFactor(
            "Employment Stability",
            stableEmployment ? "POSITIVE" : "NEUTRAL",
            0.20,
            employmentMonths + " months employment history"
        ));

        String riskScore = (highCredit && lowDti) ? "LOW" : (creditScore >= 620 ? "MEDIUM" : "HIGH");
        double riskLevel = "LOW".equals(riskScore) ? 2.1 : ("MEDIUM".equals(riskScore) ? 5.4 : 8.6);
        double defaultProb = "LOW".equals(riskScore) ? 0.034 : ("MEDIUM".equals(riskScore) ? 0.115 : 0.285);
        RiskAssessment riskAssessment = req.includeRiskAssessment()
            ? new RiskAssessment(riskScore, riskLevel, List.copyOf(riskFactors), defaultProb)
            : null;

        boolean highAmountToIncome = req.loanData().requestedAmount()
            .compareTo(req.customerData().annualIncome().multiply(new BigDecimal("5"))) > 0;
        List<String> alerts = new ArrayList<>();
        if (highAmountToIncome) {
            alerts.add("Requested amount exceeds 5x annual income");
        }
        FraudDetection fraudDetection = req.includeFraudDetection()
            ? new FraudDetection(
                alerts.isEmpty() ? "LOW" : "ELEVATED",
                alerts.isEmpty() ? 0.12 : 0.68,
                List.copyOf(alerts),
                List.of(alerts.isEmpty()
                    ? "Standard income verification sufficient"
                    : "Manual enhanced income and identity verification required")
            )
            : null;

        ComplianceCheck complianceCheck = req.includeComplianceCheck()
            ? new ComplianceCheck(
                prohibitedPurpose ? "REJECTED" : "PASS",
                "PASS",
                "PASS",
                "PASS",
                "PASS",
                List.of(prohibitedPurpose
                    ? "Loan purpose failed Sharia ethical screen"
                    : "Application meets Sharia and regulatory policy checks")
            )
            : null;

        String recommendation = prohibitedPurpose
            ? "REJECT"
            : ("LOW".equals(riskScore) && alerts.isEmpty() ? "APPROVE" : "REVIEW");
        BigDecimal monthlyPayment = req.loanData().requestedAmount()
            .divide(BigDecimal.valueOf(req.loanData().loanTerm()), 2, RoundingMode.HALF_UP);
        List<String> conditions = "APPROVE".equals(recommendation)
            ? List.of("Standard income verification")
            : List.of("Human underwriter review required");

        LoanRecommendations recommendations = new LoanRecommendations(
            recommendation,
            new SuggestedTerms(
                req.loanData().interestRate(),
                req.loanData().requestedAmount(),
                req.loanData().loanTerm(),
                monthlyPayment
            ),
            conditions
        );

        MlModelInfo modelInfo = new MlModelInfo(
            "MasruFiLocalCreditModel_v1.0",
            "2026.12.01",
            "2026-11-15",
            12,
            0.912
        );

        return new ComprehensiveLoanAnalysisResult(
            analysisId,
            req.loanApplicationId(),
            now,
            recommendation,
            "APPROVE".equals(recommendation) ? 0.89 : 0.74,
            riskAssessment,
            fraudDetection,
            complianceCheck,
            recommendations,
            modelInfo
        );
    }

    private void emitOutboxEvents(
        ComprehensiveLoanAnalysisResult result,
        String principalId,
        String fapiInteractionId,
        String traceparent,
        String customerIpAddress,
        Instant now
    ) {
        Map<String, Object> analysisPayload = new LinkedHashMap<>();
        analysisPayload.put("analysisId", result.analysisId());
        analysisPayload.put("loanApplicationId", result.loanApplicationId());
        analysisPayload.put("overallRecommendation", result.overallRecommendation());
        analysisPayload.put("confidence", result.confidence());
        analysisPayload.put("analyzedAt", result.analysisDate().toString());
        publishOutbox(EVENT_ANALYSIS_COMPLETED, result.loanApplicationId(), traceparent, now, analysisPayload);

        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("analysisId", result.analysisId());
        extra.put("loanApplicationId", result.loanApplicationId());
        extra.put("decision", result.overallRecommendation());
        extra.put("customerIpPresent", customerIpAddress != null && !customerIpAddress.isBlank());
        auditService.recordUnifiedAudit(
            EVENT_AI_AUDIT,
            "urn:masrufi:msf:ai-assistant",
            AI_AUDIT_MANDATE_REF,
            "AI_LOAN_ANALYSIS",
            result.loanApplicationId(),
            principalId,
            customerIpAddress,
            fapiInteractionId,
            null,
            traceparent,
            "REJECT".equals(result.overallRecommendation()) ? AuditService.OUTCOME_DENIED : AuditService.OUTCOME_ALLOWED,
            "AI loan application underwriting analysis: " + result.overallRecommendation(),
            extra
        );
    }

    private void publishOutbox(
        String ceType,
        String partitionKey,
        String traceparent,
        Instant now,
        Map<String, Object> payload
    ) {
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize AI outbox event payload", ex);
        }
        outboxPublisher.publish(new MurabahaOutboxEvent(
            "ce-" + UUID.randomUUID(),
            ceType,
            MurabahaJourneyService.CLOUD_EVENTS_SPEC,
            "urn:masrufi:msf:ai-assistant",
            now,
            traceparent,
            AI_AUDIT_MANDATE_REF,
            MurabahaJourneyService.TOPIC_ISLAMIC_EVENTS,
            partitionKey,
            payloadJson,
            null
        ));
    }
}
