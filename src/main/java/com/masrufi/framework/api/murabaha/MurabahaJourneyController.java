package com.masrufi.framework.api.murabaha;

import com.masrufi.framework.application.murabaha.AgentKillSwitchService;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.infrastructure.security.DPoPSecured;
import com.masrufi.framework.infrastructure.security.FAPISecured;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Thin FAPI2-protected REST controller for the bounded MSF-J1 Murabaha financing journey.
 */
@RestController
@RequestMapping("/api/v1/msf")
@DPoPSecured
@FAPISecured
public class MurabahaJourneyController {

    private final MurabahaJourneyService journeyService;
    private final AgentKillSwitchService killSwitchService;

    public MurabahaJourneyController(MurabahaJourneyService journeyService) {
        this(journeyService, null);
    }

    @Autowired
    public MurabahaJourneyController(
        MurabahaJourneyService journeyService,
        ObjectProvider<AgentKillSwitchService> killSwitchServiceProvider
    ) {
        this.journeyService = Objects.requireNonNull(journeyService, "journeyService must not be null");
        this.killSwitchService = killSwitchServiceProvider != null ? killSwitchServiceProvider.getIfAvailable() : null;
    }

    @PostMapping(
        path = "/mandates",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasRole('MSF_AGENT')")
    public ResponseEntity<MurabahaJourneyDtos.MandateResponse> createMandate(
        Authentication authentication,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.CreateMandateRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        AgentMandate created = journeyService.createMandate(
            idempotencyKey,
            authentication.getName(),
            request.agentId(),
            request.customerId(),
            request.scopes(),
            request.maxFinancingMinor(),
            request.dailyAggregateCapMinor(),
            request.currency(),
            request.allowedAssetCategories(),
            request.expiresAt()
        );
        return ResponseEntity.status(HttpStatus.CREATED)
            .headers(headers)
            .body(MurabahaJourneyDtos.MandateResponse.from(created));
    }

    @GetMapping(path = "/mandates/{mandateId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'SHARIA_AUDITOR')")
    public ResponseEntity<MurabahaJourneyDtos.MandateResponse> getMandate(
        Authentication authentication,
        @PathVariable("mandateId") String mandateId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        AgentMandate mandate = journeyService.getMandate(
            mandateId,
            authentication.getName(),
            isShariaAuditor(authentication)
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.MandateResponse.from(mandate));
    }

    @PostMapping(
        path = "/mandates/{mandateId}/revoke",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'SHARIA_AUDITOR')")
    public ResponseEntity<MurabahaJourneyDtos.MandateResponse> revokeMandate(
        Authentication authentication,
        @PathVariable("mandateId") String mandateId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.RevokeMandateRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        AgentMandate revoked = journeyService.revokeMandate(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            isShariaAuditor(authentication),
            isHumanSigner(authentication),
            mandateId,
            request.reason()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.MandateResponse.from(revoked));
    }

    @PostMapping(
        path = "/murabaha/requests",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasRole('MSF_AGENT')")
    public ResponseEntity<MurabahaJourneyDtos.MurabahaCaseResponse> requestFinancing(
        Authentication authentication,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.CreateMurabahaFinancingRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        MurabahaFinancingCase created = journeyService.requestFinancing(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            request.mandateId(),
            request.customerId(),
            request.assetCategory(),
            request.assetDescription(),
            request.supplierRef(),
            request.costPriceMinor(),
            request.proposedMarkupMinor(),
            request.currency(),
            request.installmentCount(),
            request.shariaRuleVersion()
        );
        return ResponseEntity.status(HttpStatus.CREATED)
            .headers(headers)
            .body(MurabahaJourneyDtos.MurabahaCaseResponse.from(created));
    }

    @PostMapping(
        path = "/murabaha/requests/{caseId}/screen",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasRole('MSF_AGENT')")
    public ResponseEntity<MurabahaJourneyDtos.MurabahaCaseResponse> screenFinancing(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.ScreenMurabahaRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        MurabahaFinancingCase screened = journeyService.screenFinancing(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            caseId,
            request.mandateId(),
            request.supplierOwnershipVerified(),
            request.fixedNonCompoundingPrice()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.MurabahaCaseResponse.from(screened));
    }

    @PostMapping(
        path = "/murabaha/requests/{caseId}/asset-ownership",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasRole('MSF_AGENT')")
    public ResponseEntity<MurabahaJourneyDtos.MurabahaCaseResponse> recordAssetOwnership(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.RecordAssetOwnershipRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        MurabahaFinancingCase updated = journeyService.recordFinancierAssetOwnership(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            caseId,
            request.mandateId(),
            request.financierOwned(),
            request.assetAcquisitionRef(),
            request.ownershipEvidenceRef()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.MurabahaCaseResponse.from(updated));
    }

    @PostMapping(
        path = "/murabaha/requests/{caseId}/contract",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasRole('MSF_AGENT')")
    public ResponseEntity<MurabahaJourneyDtos.MurabahaCaseResponse> prepareContract(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.PrepareMurabahaContractRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        MurabahaFinancingCase prepared = journeyService.prepareContract(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            caseId,
            request.mandateId(),
            request.assetAcquisitionRef()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.MurabahaCaseResponse.from(prepared));
    }

    @PatchMapping(
        path = "/murabaha/requests/{caseId}/markup",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasRole('MSF_AGENT')")
    public ResponseEntity<MurabahaJourneyDtos.MurabahaCaseResponse> amendMarkup(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.AmendMarkupRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        MurabahaFinancingCase updated = journeyService.amendMarkup(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            caseId,
            request.mandateId(),
            request.newMarkupMinor()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.MurabahaCaseResponse.from(updated));
    }

    @PostMapping(
        path = "/murabaha/requests/{caseId}/profit-rate-disclosure",
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'MSF_CUSTOMER', 'HUMAN_SIGNER')")
    public ResponseEntity<MurabahaJourneyDtos.ProfitRateDisclosureResponse> discloseProfitRate(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        MurabahaJourneyService.ProfitRateDisclosureResult disclosed = journeyService.discloseProfitRate(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            caseId
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.ProfitRateDisclosureResponse.from(disclosed));
    }

    @PostMapping(
        path = "/murabaha/requests/{caseId}/sign",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasRole('HUMAN_SIGNER')")
    public ResponseEntity<MurabahaJourneyDtos.MurabahaCaseResponse> signContract(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.HumanSignatureRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        MurabahaFinancingCase signed = journeyService.signContract(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            caseId,
            request.humanSignerId(),
            request.signatureReference(),
            request.approved()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.MurabahaCaseResponse.from(signed));
    }

    @PostMapping(
        path = "/murabaha/requests/{caseId}/schedule",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasRole('MSF_AGENT')")
    public ResponseEntity<MurabahaJourneyDtos.MurabahaCaseResponse> generateSchedule(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.GenerateScheduleRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        MurabahaFinancingCase scheduled = journeyService.generateSchedule(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            caseId,
            request.mandateId(),
            request.firstDueDate()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.MurabahaCaseResponse.from(scheduled));
    }

    @PostMapping(
        path = "/murabaha/requests/{caseId}/instalments/{installmentNumber}/pay",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('MSF_CUSTOMER', 'HUMAN_SIGNER')")
    public ResponseEntity<MurabahaJourneyDtos.InstallmentPaymentResponse> payInstallment(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @PathVariable("installmentNumber") int installmentNumber,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody(required = false) MurabahaJourneyDtos.PayInstallmentRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        int daysLate = request != null && request.daysLate() != null ? request.daysLate() : 0;
        MurabahaJourneyService.InstallmentPaymentResult paid = journeyService.payInstallment(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            caseId,
            installmentNumber,
            daysLate
        );
        return ResponseEntity.status(HttpStatus.CREATED)
            .headers(headers)
            .body(MurabahaJourneyDtos.InstallmentPaymentResponse.from(paid));
    }

    @PostMapping(
        path = "/murabaha/requests/{caseId}/settle",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('MSF_CUSTOMER', 'HUMAN_SIGNER')")
    public ResponseEntity<MurabahaJourneyDtos.EarlySettlementResponse> settleEarly(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody(required = false) MurabahaJourneyDtos.EarlySettlementRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        String ruleVersion = request != null ? request.ruleVersion() : null;
        MurabahaJourneyService.EarlySettlementResult settled = journeyService.settleEarly(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            caseId,
            ruleVersion
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.EarlySettlementResponse.from(settled));
    }

    @GetMapping(path = "/murabaha/requests/{caseId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'MSF_CUSTOMER', 'SHARIA_AUDITOR')")
    public ResponseEntity<MurabahaJourneyDtos.MurabahaCaseResponse> getCase(
        Authentication authentication,
        @PathVariable("caseId") String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        MurabahaFinancingCase financingCase = journeyService.getCase(
            caseId,
            authentication.getName(),
            isShariaAuditor(authentication),
            isMsfCustomer(authentication)
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.MurabahaCaseResponse.from(financingCase));
    }

    @GetMapping(path = "/murabaha/outbox", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('MSF_AGENT', 'HUMAN_SIGNER', 'MSF_CUSTOMER', 'SHARIA_AUDITOR')")
    public ResponseEntity<MurabahaJourneyDtos.OutboxSnapshotResponse> listOutbox(
        Authentication authentication,
        @RequestParam(value = "caseId", required = false) String caseId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        List<MurabahaJourneyDtos.OutboxEventView> events = journeyService.getOutboxEvents(
                caseId,
                authentication.getName(),
                isShariaAuditor(authentication),
                isMsfCustomer(authentication)
            ).stream()
            .map(MurabahaJourneyDtos.OutboxEventView::from)
            .toList();
        return ResponseEntity.ok()
            .headers(headers)
            .body(new MurabahaJourneyDtos.OutboxSnapshotResponse(events));
    }

    @PostMapping(
        path = "/agents/{agentId}/kill-switch/engage",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('SHARIA_AUDITOR', 'ADMIN')")
    public ResponseEntity<MurabahaJourneyDtos.AgentKillSwitchResponse> engageKillSwitch(
        Authentication authentication,
        @PathVariable("agentId") String agentId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.KillSwitchReasonRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        AgentKillSwitch result = requireKillSwitchService().engage(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            resolveKillSwitchActorType(authentication),
            agentId,
            request.reason()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.AgentKillSwitchResponse.from(result));
    }

    @PostMapping(
        path = "/agents/{agentId}/kill-switch/release",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('SHARIA_AUDITOR', 'ADMIN')")
    public ResponseEntity<MurabahaJourneyDtos.AgentKillSwitchResponse> releaseKillSwitch(
        Authentication authentication,
        @PathVariable("agentId") String agentId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestHeader(value = "traceparent", required = false) String traceparent,
        @Valid @RequestBody MurabahaJourneyDtos.KillSwitchReasonRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        AgentKillSwitch result = requireKillSwitchService().release(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            resolveKillSwitchActorType(authentication),
            agentId,
            request.reason()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.AgentKillSwitchResponse.from(result));
    }

    @GetMapping(path = "/agents/{agentId}/kill-switch", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('SHARIA_AUDITOR', 'ADMIN', 'MSF_AGENT')")
    public ResponseEntity<MurabahaJourneyDtos.AgentKillSwitchResponse> getKillSwitchStatus(
        @PathVariable("agentId") String agentId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        AgentKillSwitch result = requireKillSwitchService().getStatus(agentId);
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.AgentKillSwitchResponse.from(result));
    }

    private AgentKillSwitchService requireKillSwitchService() {
        if (killSwitchService == null) {
            throw new IllegalStateException("AgentKillSwitchService is not configured");
        }
        return killSwitchService;
    }

    private static String resolveKillSwitchActorType(Authentication authentication) {
        if (isShariaAuditor(authentication)) {
            return "SHARIA_AUDITOR";
        }
        boolean isAdmin = authentication.getAuthorities().stream()
            .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        return isAdmin ? "ADMIN" : "UNKNOWN";
    }

    private static boolean isShariaAuditor(Authentication authentication) {
        return authentication.getAuthorities().stream()
            .anyMatch(a -> "ROLE_SHARIA_AUDITOR".equals(a.getAuthority()));
    }

    private static boolean isHumanSigner(Authentication authentication) {
        return authentication.getAuthorities().stream()
            .anyMatch(a -> "ROLE_HUMAN_SIGNER".equals(a.getAuthority()));
    }

    private static boolean isMsfCustomer(Authentication authentication) {
        return authentication.getAuthorities().stream()
            .anyMatch(a -> "ROLE_MSF_CUSTOMER".equals(a.getAuthority()) || "ROLE_HUMAN_SIGNER".equals(a.getAuthority()));
    }

    private static HttpHeaders correlationHeaders(String fapiInteractionId, String traceparent) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-FAPI-Interaction-ID", fapiInteractionId);
        headers.set("traceparent", MurabahaJourneyService.resolveTraceparent(traceparent));
        return headers;
    }
}
