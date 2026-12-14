package com.masrufi.framework.api.murabaha;

import com.masrufi.framework.application.murabaha.AgentKillSwitchService;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
import com.masrufi.framework.infrastructure.security.DPoPSecured;
import com.masrufi.framework.infrastructure.security.FAPISecured;
import jakarta.validation.Valid;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * FAPI 2.0 + RFC 9449 DPoP protected REST controller for per-agent Murabaha kill-switch controls (MSF-26).
 * Restricted strictly to {@code ROLE_SHARIA_AUDITOR} and {@code ROLE_ADMIN}; acting party is derived from
 * the authenticated JWT subject.
 */
@RestController
@RequestMapping("/api/v1/msf")
@DPoPSecured
@FAPISecured
public class AgentKillSwitchController {

    private final AgentKillSwitchService killSwitchService;

    public AgentKillSwitchController(AgentKillSwitchService killSwitchService) {
        this.killSwitchService = Objects.requireNonNull(killSwitchService, "killSwitchService must not be null");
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
        @Valid @RequestBody MurabahaJourneyDtos.AgentKillSwitchCommandRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        AgentKillSwitch state = killSwitchService.engage(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            agentId,
            request.reason()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.AgentKillSwitchResponse.from(state));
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
        @Valid @RequestBody MurabahaJourneyDtos.AgentKillSwitchCommandRequest request
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        AgentKillSwitch state = killSwitchService.release(
            idempotencyKey,
            fapiInteractionId,
            headers.getFirst("traceparent"),
            authentication.getName(),
            agentId,
            request.reason()
        );
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.AgentKillSwitchResponse.from(state));
    }

    @GetMapping(path = "/agents/{agentId}/kill-switch", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('SHARIA_AUDITOR', 'ADMIN')")
    public ResponseEntity<MurabahaJourneyDtos.AgentKillSwitchResponse> getKillSwitchStatus(
        @PathVariable("agentId") String agentId,
        @RequestHeader("X-FAPI-Interaction-ID") String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        HttpHeaders headers = correlationHeaders(fapiInteractionId, traceparent);
        AgentKillSwitch state = killSwitchService.getStatus(agentId);
        return ResponseEntity.ok()
            .headers(headers)
            .body(MurabahaJourneyDtos.AgentKillSwitchResponse.from(state));
    }

    private static HttpHeaders correlationHeaders(String fapiInteractionId, String traceparent) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-FAPI-Interaction-ID", fapiInteractionId);
        headers.set("traceparent", MurabahaJourneyService.resolveTraceparent(traceparent));
        return headers;
    }
}
