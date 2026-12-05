package com.masrufi.framework.api.ai;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Strictly typed DTO records for the FAPI 2.0 + DPoP AI Assistant API (zero Map&lt;String, Object&gt;).
 */
public final class AiAssistantDtos {

    private static final String ID_REGEX = "^[a-zA-Z0-9._:-]{1,64}$";

    private AiAssistantDtos() {}

    public record ComprehensiveLoanAnalysisRequest(
        @NotBlank @Pattern(regexp = ID_REGEX) String loanApplicationId,
        @NotBlank String analysisType,
        boolean includeRiskAssessment,
        boolean includeFraudDetection,
        boolean includeComplianceCheck,
        @NotNull @Valid CustomerFinancialProfile customerData,
        @NotNull @Valid LoanRequestProfile loanData
    ) {}

    public record CustomerFinancialProfile(
        @NotNull @Min(300) @Max(850) Integer creditScore,
        @NotNull @DecimalMin("0.01") BigDecimal annualIncome,
        @NotNull @DecimalMin("0.00") @DecimalMax("1.00") BigDecimal debtToIncomeRatio,
        @NotNull @Min(0) Integer employmentHistory,
        @NotBlank String homeOwnership
    ) {}

    public record LoanRequestProfile(
        @NotNull @DecimalMin("1.00") BigDecimal requestedAmount,
        @NotBlank String loanPurpose,
        @NotNull @Min(1) @Max(360) Integer loanTerm,
        @NotNull @DecimalMin("0.00") BigDecimal interestRate
    ) {}

    public record RiskFactor(
        String factor,
        String impact,
        double weight,
        String description
    ) {}

    public record RiskAssessment(
        String riskScore,
        double riskLevel,
        List<RiskFactor> riskFactors,
        double probabilityOfDefault
    ) {}

    public record FraudDetection(
        String fraudRisk,
        double fraudScore,
        List<String> alerts,
        List<String> verificationRecommendations
    ) {}

    public record ComplianceCheck(
        String shariaCompliance,
        String tilaCompliance,
        String respaCompliance,
        String fdcpaCompliance,
        String fairLendingCompliance,
        List<String> regulatoryNotes
    ) {}

    public record SuggestedTerms(
        BigDecimal markupOrRate,
        BigDecimal loanAmount,
        int term,
        BigDecimal monthlyPayment
    ) {}

    public record LoanRecommendations(
        String approvalRecommendation,
        SuggestedTerms suggestedTerms,
        List<String> conditions
    ) {}

    public record MlModelInfo(
        String primaryModel,
        String modelVersion,
        String trainingDataDate,
        int features,
        double accuracy
    ) {}

    public record ComprehensiveLoanAnalysisResult(
        String analysisId,
        String loanApplicationId,
        Instant analysisDate,
        String overallRecommendation,
        double confidence,
        RiskAssessment riskAssessment,
        FraudDetection fraudDetection,
        ComplianceCheck complianceCheck,
        LoanRecommendations recommendations,
        MlModelInfo mlModelInfo
    ) {}
}
