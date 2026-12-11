package com.masrufi.framework.api.loan;

import com.masrufi.framework.api.loan.LoanDtos.CreateLoanRequest;
import com.masrufi.framework.api.loan.LoanDtos.IdempotencyStatusResponse;
import com.masrufi.framework.api.loan.LoanDtos.LoanPaymentHistoryResponse;
import com.masrufi.framework.api.loan.LoanDtos.LoanPaymentReceiptResponse;
import com.masrufi.framework.api.loan.LoanDtos.LoanSummaryResponse;
import com.masrufi.framework.api.loan.LoanDtos.ProcessLoanPaymentRequest;
import com.masrufi.framework.api.loan.LoanDtos.ProcessWaterfallPaymentRequest;
import com.masrufi.framework.api.loan.LoanDtos.WaterfallAllocationResponse;
import com.masrufi.framework.application.loan.LoanOrchestrationService;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.service.LoanNotFoundException;
import com.masrufi.framework.application.waterfall.WaterfallAllocationResult;
import com.masrufi.framework.infrastructure.security.DPoPSecured;
import com.masrufi.framework.infrastructure.security.FAPISecured;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hexagonal REST adapter exposing FAPI 2.0 + RFC 9449 DPoP secured Qard Hassan loan operations.
 */
@RestController
@RequestMapping("/api/v1/loans")
@DPoPSecured
@FAPISecured
@Validated
public class LoanController {

    private static final String UUID_REGEX =
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";
    private static final String UUID_MSG = "X-FAPI-Interaction-ID must be a valid UUID";

    private static final Set<String> PRIVILEGED_ROLES = Set.of(
        "ROLE_LOAN_OFFICER",
        "ROLE_UNDERWRITER",
        "ROLE_SHARIA_AUDITOR",
        "ROLE_ADMIN"
    );

    private final LoanOrchestrationService loanOrchestrationService;

    public LoanController(LoanOrchestrationService loanOrchestrationService) {
        this.loanOrchestrationService = Objects.requireNonNull(
            loanOrchestrationService,
            "loanOrchestrationService must not be null"
        );
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('LOAN_OFFICER', 'UNDERWRITER', 'ADMIN')")
    public ResponseEntity<LoanSummaryResponse> createLoan(
        Authentication authentication,
        @Valid @RequestBody CreateLoanRequest request,
        @RequestHeader("X-FAPI-Interaction-ID") @NotBlank @Pattern(regexp = UUID_REGEX, message = UUID_MSG) String fapiInteractionId,
        @RequestHeader("X-Idempotency-Key") @NotBlank String idempotencyKey,
        @RequestHeader(value = "X-FAPI-Auth-Date", required = false) String fapiAuthDate,
        @RequestHeader(value = "X-FAPI-Customer-IP-Address", required = false) String customerIpAddress,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        String resolvedTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        LoanSummaryResponse created = loanOrchestrationService.createLoan(
            idempotencyKey,
            fapiInteractionId,
            fapiAuthDate,
            customerIpAddress,
            resolvedTraceparent,
            authentication.getName(),
            request
        );
        HttpHeaders headers = correlationHeaders(fapiInteractionId, resolvedTraceparent);
        headers.set("X-Idempotency-Key", idempotencyKey);
        return ResponseEntity.created(URI.create("/api/v1/loans/" + created.loanId()))
            .headers(headers)
            .body(created);
    }

    @GetMapping(path = "/{loanId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'BORROWER', 'LENDER', 'LOAN_OFFICER', 'UNDERWRITER', 'SHARIA_AUDITOR', 'ADMIN')")
    public ResponseEntity<LoanSummaryResponse> getLoan(
        Authentication authentication,
        @PathVariable("loanId") @NotBlank String loanId,
        @RequestHeader("X-FAPI-Interaction-ID") @NotBlank @Pattern(regexp = UUID_REGEX, message = UUID_MSG) String fapiInteractionId,
        @RequestHeader(value = "X-FAPI-Auth-Date", required = false) String fapiAuthDate,
        @RequestHeader(value = "X-FAPI-Customer-IP-Address", required = false) String customerIpAddress,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        String resolvedTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        LoanSummaryResponse summary = loanOrchestrationService.getLoan(
            loanId,
            authentication.getName(),
            hasPrivilegedRole(authentication),
            fapiInteractionId,
            fapiAuthDate,
            customerIpAddress,
            resolvedTraceparent
        );
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, resolvedTraceparent))
            .body(summary);
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'BORROWER', 'LOAN_OFFICER', 'UNDERWRITER', 'SHARIA_AUDITOR', 'ADMIN')")
    public ResponseEntity<List<LoanSummaryResponse>> getLoansByBorrower(
        Authentication authentication,
        @RequestParam("borrowerId") @NotBlank String borrowerId,
        @RequestHeader("X-FAPI-Interaction-ID") @NotBlank @Pattern(regexp = UUID_REGEX, message = UUID_MSG) String fapiInteractionId,
        @RequestHeader(value = "X-FAPI-Auth-Date", required = false) String fapiAuthDate,
        @RequestHeader(value = "X-FAPI-Customer-IP-Address", required = false) String customerIpAddress,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        String resolvedTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        List<LoanSummaryResponse> loans = loanOrchestrationService.getLoansByBorrower(
            borrowerId,
            authentication.getName(),
            hasPrivilegedRole(authentication),
            fapiInteractionId,
            fapiAuthDate,
            customerIpAddress,
            resolvedTraceparent
        );
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, resolvedTraceparent))
            .body(loans);
    }

    @GetMapping(path = "/{loanId}/payments", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'BORROWER', 'LOAN_OFFICER', 'UNDERWRITER', 'ADMIN')")
    public ResponseEntity<LoanPaymentHistoryResponse> getLoanPaymentHistory(
        Authentication authentication,
        @PathVariable("loanId") @NotBlank String loanId,
        @RequestHeader("X-FAPI-Interaction-ID") @NotBlank @Pattern(regexp = UUID_REGEX, message = UUID_MSG) String fapiInteractionId,
        @RequestHeader(value = "X-FAPI-Customer-IP-Address", required = false) String customerIpAddress,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        String resolvedTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        LoanPaymentHistoryResponse history = loanOrchestrationService.getLoanPaymentHistory(
            loanId,
            authentication.getName(),
            hasPrivilegedRole(authentication),
            fapiInteractionId,
            customerIpAddress,
            resolvedTraceparent
        );
        return ResponseEntity.ok()
            .headers(correlationHeaders(fapiInteractionId, resolvedTraceparent))
            .body(history);
    }

    @PostMapping(
        path = "/{loanId}/payments",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('CUSTOMER', 'BORROWER', 'LOAN_OFFICER', 'UNDERWRITER', 'ADMIN')")
    public ResponseEntity<LoanPaymentReceiptResponse> processRepayment(
        Authentication authentication,
        @PathVariable("loanId") @NotBlank String loanId,
        @Valid @RequestBody ProcessLoanPaymentRequest request,
        @RequestHeader("X-FAPI-Interaction-ID") @NotBlank @Pattern(regexp = UUID_REGEX, message = UUID_MSG) String fapiInteractionId,
        @RequestHeader("X-Idempotency-Key") @NotBlank String idempotencyKey,
        @RequestHeader(value = "X-FAPI-Auth-Date", required = false) String fapiAuthDate,
        @RequestHeader(value = "X-FAPI-Customer-IP-Address", required = false) String customerIpAddress,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        String resolvedTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        LoanPaymentReceiptResponse receipt = loanOrchestrationService.processRepayment(
            loanId,
            idempotencyKey,
            fapiInteractionId,
            fapiAuthDate,
            customerIpAddress,
            resolvedTraceparent,
            authentication.getName(),
            hasPrivilegedRole(authentication),
            request
        );
        HttpHeaders headers = correlationHeaders(fapiInteractionId, resolvedTraceparent);
        headers.set("X-Idempotency-Key", idempotencyKey);
        return ResponseEntity.ok().headers(headers).body(receipt);
    }

    @PostMapping(
        path = "/{loanId}/payments/waterfall",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('LOAN_OFFICER', 'UNDERWRITER', 'ADMIN')")
    public ResponseEntity<WaterfallAllocationResponse> processWaterfallPayment(
        Authentication authentication,
        @PathVariable("loanId") @NotBlank String loanId,
        @Valid @RequestBody ProcessWaterfallPaymentRequest request,
        @RequestHeader("X-FAPI-Interaction-ID") @NotBlank @Pattern(regexp = UUID_REGEX, message = UUID_MSG) String fapiInteractionId,
        @RequestHeader("X-Idempotency-Key") @NotBlank String idempotencyKey,
        @RequestHeader(value = "X-FAPI-Auth-Date", required = false) String fapiAuthDate,
        @RequestHeader(value = "X-FAPI-Customer-IP-Address", required = false) String customerIpAddress,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        String resolvedTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        WaterfallAllocationResult result = loanOrchestrationService.processWaterfallPayment(
            request.toCommand(loanId, fapiInteractionId, idempotencyKey),
            fapiAuthDate,
            customerIpAddress,
            resolvedTraceparent,
            authentication.getName(),
            hasPrivilegedRole(authentication)
        );
        WaterfallAllocationResponse response = WaterfallAllocationResponse.from(result);
        HttpHeaders headers = correlationHeaders(fapiInteractionId, resolvedTraceparent);
        headers.set("X-Idempotency-Key", idempotencyKey);
        return ResponseEntity.ok().headers(headers).body(response);
    }

    @GetMapping(
        path = "/idempotency/{operation}/{idempotencyKey}",
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    @PreAuthorize("hasAnyRole('CUSTOMER', 'BORROWER', 'LOAN_OFFICER', 'UNDERWRITER', 'ADMIN')")
    public ResponseEntity<IdempotencyStatusResponse> getIdempotencyStatus(
        Authentication authentication,
        @PathVariable("operation") @NotBlank String operation,
        @PathVariable("idempotencyKey") @NotBlank String idempotencyKey,
        @RequestHeader("X-FAPI-Interaction-ID") @NotBlank @Pattern(regexp = UUID_REGEX, message = UUID_MSG) String fapiInteractionId,
        @RequestHeader(value = "traceparent", required = false) String traceparent
    ) {
        String normalizedOp = operation.trim().toLowerCase(Locale.ROOT);
        String resolvedTraceparent = MurabahaJourneyService.resolveTraceparent(traceparent);
        HttpHeaders headers = correlationHeaders(fapiInteractionId, resolvedTraceparent);
        IdempotencyStatusResponse body = loanOrchestrationService.lookupIdempotencyRecord(
                normalizedOp,
                authentication.getName(),
                idempotencyKey
            )
            .map(summary -> IdempotencyStatusResponse.from(normalizedOp, summary))
            .orElseThrow(() -> new LoanNotFoundException(
                "Idempotency record not found for operation: " + normalizedOp
            ));
        return ResponseEntity.ok().headers(headers).body(body);
    }

    private static boolean hasPrivilegedRole(Authentication authentication) {
        return authentication.getAuthorities().stream()
            .anyMatch(authority -> PRIVILEGED_ROLES.contains(authority.getAuthority()));
    }

    private static HttpHeaders correlationHeaders(String fapiInteractionId, String traceparent) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-FAPI-Interaction-ID", fapiInteractionId);
        headers.set("traceparent", traceparent);
        return headers;
    }
}
