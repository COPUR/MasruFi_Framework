package com.masrufi.framework.api.ai;

import com.masrufi.framework.application.ai.AIAssistantApplicationService;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.infrastructure.security.DPoPSecured;
import com.masrufi.framework.infrastructure.security.FAPISecured;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * FAPI 2.0 + RFC 9449 DPoP secured REST controller for AI-assisted loan underwriting analysis.
 */
@RestController
@RequestMapping("/api/v1/ai")
@DPoPSecured
@FAPISecured
@Validated
public class AIAssistantRestController {

    private final AIAssistantApplicationService aiAssistantService;

    public AIAssistantRestController(AIAssistantApplicationService aiAssistantService) {
        this.aiAssistantService = Objects.requireNonNull(
            aiAssistantService,
            "aiAssistantService must not be null"
        );
    }

    @PostMapping(
        path = "/analyze/loan-application",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('LOAN_OFFICER', 'UNDERWRITER')")
    public ResponseEntity<AiAssistantDtos.ComprehensiveLoanAnalysisResult> analyzeLoanApplication(
        Authentication authentication,
        @Valid @RequestBody AiAssistantDtos.ComprehensiveLoanAnalysisRequest request,
        @RequestHeader("X-FAPI-Interaction-ID") @NotNull String fapiInteractionId,
        @RequestHeader("X-Idempotency-Key") @NotBlank String idempotencyKey,
        @RequestHeader(value = "X-FAPI-Auth-Date", required = false) String fapiAuthDate,
        @RequestHeader(value = "X-FAPI-Customer-IP-Address", required = false) String customerIpAddress,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        String resolvedTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        AiAssistantDtos.ComprehensiveLoanAnalysisResult result = aiAssistantService.analyzeLoanApplication(
            idempotencyKey,
            fapiInteractionId,
            resolvedTraceparent,
            authentication.getName(),
            customerIpAddress,
            request
        );
        HttpHeaders headers = correlationHeaders(fapiInteractionId, resolvedTraceparent);
        headers.set("X-Idempotency-Key", idempotencyKey);
        return ResponseEntity.ok().headers(headers).body(result);
    }

    @GetMapping(path = "/analyses/{analysisId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('LOAN_OFFICER', 'UNDERWRITER', 'SHARIA_AUDITOR')")
    public ResponseEntity<AiAssistantDtos.ComprehensiveLoanAnalysisResult> getAnalysis(
        Authentication authentication,
        @PathVariable("analysisId") String analysisId,
        @RequestHeader("X-FAPI-Interaction-ID") @NotNull String fapiInteractionId,
        @RequestHeader(value = "X-FAPI-Customer-IP-Address", required = false) String customerIpAddress,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        String resolvedTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        boolean shariaAuditor = authentication.getAuthorities().stream()
            .anyMatch(a -> "ROLE_SHARIA_AUDITOR".equals(a.getAuthority()));
        AiAssistantDtos.ComprehensiveLoanAnalysisResult result = aiAssistantService.getAnalysis(
            analysisId,
            authentication.getName(),
            shariaAuditor,
            fapiInteractionId,
            customerIpAddress,
            resolvedTraceparent
        );
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, resolvedTraceparent))
            .body(result);
    }

    private static HttpHeaders correlationHeaders(String fapiInteractionId, String traceparent) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-FAPI-Interaction-ID", fapiInteractionId);
        headers.set("traceparent", traceparent);
        return headers;
    }
}
