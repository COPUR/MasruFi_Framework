package com.masrufi.framework.api.contracts;

import com.masrufi.framework.application.contracts.IslamicContractCatalogService;
import com.masrufi.framework.application.contracts.IslamicContractSummary;
import com.masrufi.framework.infrastructure.security.DPoPSecured;
import com.masrufi.framework.infrastructure.security.FAPISecured;
import com.masrufi.framework.infrastructure.security.Fapi2ControllerSecurityInterceptor;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * FAPI 2.0 + RFC 9449 DPoP read-only API exposing the six MasruFi Islamic contract models
 * and their service/migration lifecycle metadata.
 */
@RestController
@RequestMapping("/api/v1/msf/contracts")
@DPoPSecured
@FAPISecured
public class IslamicContractCatalogController {

    private final IslamicContractCatalogService catalogService;

    public IslamicContractCatalogController(IslamicContractCatalogService catalogService) {
        this.catalogService = Objects.requireNonNull(catalogService, "catalogService must not be null");
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'SHARIA_AUDITOR', 'LOAN_OFFICER')")
    public ResponseEntity<CatalogResponse> listContracts(
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        List<IslamicContractSummary> contracts = catalogService.listContracts();
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, traceparent))
            .body(new CatalogResponse(contracts.size(), contracts));
    }

    @GetMapping(path = "/{contractType}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'SHARIA_AUDITOR', 'LOAN_OFFICER')")
    public ResponseEntity<IslamicContractSummary> getContract(
        @PathVariable("contractType") String contractType,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        IslamicContractSummary summary = catalogService.getContract(contractType);
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, traceparent))
            .body(summary);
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

    public record CatalogResponse(int totalCount, List<IslamicContractSummary> contracts) {}
}
