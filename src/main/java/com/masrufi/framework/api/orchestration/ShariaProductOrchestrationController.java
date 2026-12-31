package com.masrufi.framework.api.orchestration;

import com.masrufi.framework.api.orchestration.ShariaProductOrchestrationDtos.CustomerOrchestrationsResponse;
import com.masrufi.framework.api.orchestration.ShariaProductOrchestrationDtos.InitiateOrchestrationRequest;
import com.masrufi.framework.api.orchestration.ShariaProductOrchestrationDtos.ReverseOrchestrationRequest;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationCommand;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationService;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationView;
import com.masrufi.framework.infrastructure.security.DPoPSecured;
import com.masrufi.framework.infrastructure.security.FAPISecured;
import com.masrufi.framework.infrastructure.security.Fapi2ControllerSecurityInterceptor;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * FAPI 2.0 + RFC 9449 DPoP API for MSF-41 Sharia-compliant financial product orchestration.
 */
@RestController
@RequestMapping("/api/v1/msf/orchestrations")
@DPoPSecured
@FAPISecured
public class ShariaProductOrchestrationController {

    private final ShariaProductOrchestrationService orchestrationService;

    public ShariaProductOrchestrationController(ShariaProductOrchestrationService orchestrationService) {
        this.orchestrationService = Objects.requireNonNull(
            orchestrationService,
            "orchestrationService must not be null"
        );
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'LOAN_OFFICER')")
    public ResponseEntity<ShariaProductOrchestrationView> initiateOrchestration(
        @Valid @RequestBody InitiateOrchestrationRequest request,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        Authentication authentication
    ) {
        ShariaProductOrchestrationView view = orchestrationService.initiateAndScreen(
            idempotencyKey,
            fapiInteractionId,
            traceparent,
            actorOf(authentication),
            new ShariaProductOrchestrationCommand(
                request.contractType(),
                request.customerId(),
                request.mandateId(),
                request.assetCategory(),
                request.assetDescription(),
                request.principalMinor(),
                request.profitOrRentalMinor(),
                request.currency(),
                request.shariaRuleVersion(),
                request.supplierOwnershipVerified(),
                request.fixedNonCompoundingPrice()
            )
        );
        return ResponseEntity.status(HttpStatus.CREATED)
            .headers(correlationHeaders(fapiInteractionId, traceparent))
            .body(view);
    }

    @PostMapping(path = "/{orchestrationId}/book", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'LOAN_OFFICER')")
    public ResponseEntity<ShariaProductOrchestrationView> bookOrchestration(
        @PathVariable("orchestrationId") String orchestrationId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        Authentication authentication
    ) {
        ShariaProductOrchestrationView view = orchestrationService.bookOrchestration(
            idempotencyKey,
            fapiInteractionId,
            traceparent,
            actorOf(authentication),
            orchestrationId
        );
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, traceparent))
            .body(view);
    }

    @PostMapping(path = "/{orchestrationId}/settle", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'LOAN_OFFICER')")
    public ResponseEntity<ShariaProductOrchestrationView> settleOrchestration(
        @PathVariable("orchestrationId") String orchestrationId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        Authentication authentication
    ) {
        ShariaProductOrchestrationView view = orchestrationService.settleOrchestration(
            idempotencyKey,
            fapiInteractionId,
            traceparent,
            actorOf(authentication),
            orchestrationId
        );
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, traceparent))
            .body(view);
    }

    @PostMapping(
        path = "/{orchestrationId}/reverse",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasRole('HUMAN_SIGNER')")
    public ResponseEntity<ShariaProductOrchestrationView> reverseOrchestration(
        @PathVariable("orchestrationId") String orchestrationId,
        @Valid @RequestBody ReverseOrchestrationRequest request,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        Authentication authentication
    ) {
        ShariaProductOrchestrationView view = orchestrationService.reverseOrchestration(
            idempotencyKey,
            fapiInteractionId,
            traceparent,
            actorOf(authentication),
            orchestrationId,
            request.reason()
        );
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, traceparent))
            .body(view);
    }

    @GetMapping(path = "/{orchestrationId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'SHARIA_AUDITOR', 'LOAN_OFFICER')")
    public ResponseEntity<ShariaProductOrchestrationView> getOrchestration(
        @PathVariable("orchestrationId") String orchestrationId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        ShariaProductOrchestrationView view = orchestrationService.getOrchestration(orchestrationId);
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, traceparent))
            .body(view);
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'SHARIA_AUDITOR', 'LOAN_OFFICER')")
    public ResponseEntity<CustomerOrchestrationsResponse> listByCustomer(
        @RequestParam("customerId") String customerId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        List<ShariaProductOrchestrationView> items = orchestrationService.listOrchestrationsByCustomer(customerId);
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, traceparent))
            .body(new CustomerOrchestrationsResponse(customerId.trim(), items.size(), items));
    }

    private static String actorOf(Authentication authentication) {
        return authentication != null && authentication.getName() != null
            ? authentication.getName()
            : "anonymous";
    }

    private static HttpHeaders correlationHeaders(String fapiInteractionId, String traceparent) {
        HttpHeaders headers = new HttpHeaders();
        if (Fapi2ControllerSecurityInterceptor.isValidUuid(fapiInteractionId)) {
            headers.set("X-FAPI-Interaction-ID", fapiInteractionId);
        }
        if (traceparent != null && !traceparent.isBlank()) {
            headers.set("traceparent", traceparent);
        }
        return headers;
    }
}
