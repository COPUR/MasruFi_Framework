package com.masrufi.framework.api.orchestration;

import com.masrufi.framework.api.murabaha.MurabahaProblemDetails;
import com.masrufi.framework.application.contracts.IslamicContractNotFoundException;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import com.masrufi.framework.domain.orchestration.ShariaOrchestrationStateException;
import com.masrufi.framework.domain.orchestration.ShariaProductOrchestrationNotFoundException;
import com.masrufi.framework.infrastructure.security.Fapi2ControllerSecurityInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Translates MSF-41 orchestration errors into RFC 9457 Problem Details echoing X-FAPI-Interaction-ID.
 */
@RestControllerAdvice(assignableTypes = ShariaProductOrchestrationController.class)
public class ShariaProductOrchestrationExceptionHandler {

    private static final String PROBLEM_BASE = "https://problems.masrufi.example/msf/";

    @ExceptionHandler(ShariaComplianceException.class)
    public ResponseEntity<MurabahaProblemDetails> handleShariaViolation(
        ShariaComplianceException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.UNPROCESSABLE_CONTENT,
            "sharia_compliance_violation",
            "Sharia Compliance Violation",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler(MandateViolationException.class)
    public ResponseEntity<MurabahaProblemDetails> handleMandateViolation(
        MandateViolationException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.FORBIDDEN,
            "mandate_violation",
            "Mandate Violation",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler(ShariaOrchestrationStateException.class)
    public ResponseEntity<MurabahaProblemDetails> handleIllegalState(
        ShariaOrchestrationStateException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.CONFLICT,
            "orchestration_state_conflict",
            "Orchestration State Conflict",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<MurabahaProblemDetails> handleIdempotencyConflict(
        IdempotencyConflictException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.CONFLICT,
            "idempotency_conflict",
            "Idempotency Conflict",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler({ShariaProductOrchestrationNotFoundException.class, IslamicContractNotFoundException.class})
    public ResponseEntity<MurabahaProblemDetails> handleNotFound(
        RuntimeException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.NOT_FOUND,
            "orchestration_not_found",
            "Orchestration Resource Not Found",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<MurabahaProblemDetails> handleAccessDenied(
        AccessDeniedException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.FORBIDDEN,
            "forbidden",
            "Forbidden",
            "Actor lacks required role",
            request
        );
    }

    @ExceptionHandler({
        IllegalArgumentException.class,
        MethodArgumentNotValidException.class,
        MissingRequestHeaderException.class,
        HttpMessageNotReadableException.class
    })
    public ResponseEntity<MurabahaProblemDetails> handleBadRequest(
        Exception ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.BAD_REQUEST,
            "bad_request",
            "Bad Request",
            ex.getMessage(),
            request
        );
    }

    private ResponseEntity<MurabahaProblemDetails> build(
        HttpStatus status,
        String code,
        String title,
        String detail,
        HttpServletRequest request
    ) {
        String fapiId = request.getHeader("X-FAPI-Interaction-ID");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (Fapi2ControllerSecurityInterceptor.isValidUuid(fapiId)) {
            headers.set("X-FAPI-Interaction-ID", fapiId);
        }
        MurabahaProblemDetails body = new MurabahaProblemDetails(
            URI.create(PROBLEM_BASE + code),
            title,
            status.value(),
            code,
            detail,
            request.getRequestURI(),
            fapiId
        );
        return ResponseEntity.status(status).headers(headers).body(body);
    }
}
