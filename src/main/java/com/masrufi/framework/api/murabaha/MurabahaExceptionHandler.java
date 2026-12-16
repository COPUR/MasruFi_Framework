package com.masrufi.framework.api.murabaha;

import com.masrufi.framework.application.audit.SecretRedactor;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitchEngagedException;
import com.masrufi.framework.domain.murabaha.journey.MandateCapExceededException;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseNotFoundException;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.domain.murabaha.journey.ProductFamilyBoundaryViolationException;
import com.masrufi.framework.domain.murabaha.journey.ShariaComplianceException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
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
 * Translates domain, security, and validation exceptions into RFC 9457 Problem Details.
 */
@RestControllerAdvice(assignableTypes = MurabahaJourneyController.class)
public class MurabahaExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(MurabahaExceptionHandler.class);
    private static final String PROBLEM_BASE = "https://problems.masrufi.example/msf/";

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<MurabahaProblemDetails> handleAccessDenied(
        AccessDeniedException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.FORBIDDEN,
            "forbidden",
            "Forbidden",
            "Actor lacks required role or HITL authority",
            request
        );
    }

    @ExceptionHandler(MandateCapExceededException.class)
    public ResponseEntity<MurabahaProblemDetails> handleMandateCapExceeded(
        MandateCapExceededException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.UNPROCESSABLE_ENTITY,
            "mandate_cap_exceeded",
            "Mandate Cap Exceeded",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler(AgentKillSwitchEngagedException.class)
    public ResponseEntity<MurabahaProblemDetails> handleKillSwitchEngaged(
        AgentKillSwitchEngagedException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.FORBIDDEN,
            "agent_kill_switch_engaged",
            "Agent Kill Switch Engaged",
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
            "Mandate Policy Violation",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler(ProductFamilyBoundaryViolationException.class)
    public ResponseEntity<MurabahaProblemDetails> handleProductFamilyBoundaryViolation(
        ProductFamilyBoundaryViolationException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.FORBIDDEN,
            "product_family_boundary_violation",
            "Product Family Boundary Violation",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler(ShariaComplianceException.class)
    public ResponseEntity<MurabahaProblemDetails> handleShariaCompliance(
        ShariaComplianceException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.UNPROCESSABLE_ENTITY,
            "sharia_compliance_rejected",
            "Sharia Compliance Screening Rejected",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler(MurabahaCaseNotFoundException.class)
    public ResponseEntity<MurabahaProblemDetails> handleNotFound(
        MurabahaCaseNotFoundException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.NOT_FOUND,
            "resource_not_found",
            "Resource Not Found",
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

    @ExceptionHandler(MurabahaStateConflictException.class)
    public ResponseEntity<MurabahaProblemDetails> handleStateConflict(
        MurabahaStateConflictException ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.CONFLICT,
            ex.getCode(),
            "Invalid Workflow State",
            ex.getMessage(),
            request
        );
    }

    @ExceptionHandler({
        OptimisticLockingFailureException.class,
        PessimisticLockingFailureException.class,
        DataIntegrityViolationException.class
    })
    public ResponseEntity<MurabahaProblemDetails> handleConcurrencyConflict(
        Exception ex,
        HttpServletRequest request
    ) {
        return build(
            HttpStatus.CONFLICT,
            "concurrency_conflict",
            "Concurrent Update Conflict",
            "Concurrent modification or duplicate idempotency conflict detected; retry safely",
            request
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<MurabahaProblemDetails> handleValidation(
        MethodArgumentNotValidException ex,
        HttpServletRequest request
    ) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
            .map(err -> err.getField() + ": " + err.getDefaultMessage())
            .collect(Collectors.joining("; "));
        return build(
            HttpStatus.BAD_REQUEST,
            "validation_failed",
            "Validation Failed",
            detail.isBlank() ? "Request validation failed" : detail,
            request
        );
    }

    @ExceptionHandler({
        MissingRequestHeaderException.class,
        IllegalArgumentException.class,
        HttpMessageNotReadableException.class
    })
    public ResponseEntity<MurabahaProblemDetails> handleBadRequest(
        Exception ex,
        HttpServletRequest request
    ) {
        String detail = ex instanceof HttpMessageNotReadableException
            ? "Malformed JSON request payload"
            : ex.getMessage();
        return build(
            HttpStatus.BAD_REQUEST,
            "invalid_request",
            "Bad Request",
            detail == null || detail.isBlank() ? "Invalid request" : detail,
            request
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<MurabahaProblemDetails> handleUnexpected(
        Exception ex,
        HttpServletRequest request
    ) {
        LOGGER.error("Unhandled exception at MSF Murabaha API boundary", ex);
        return build(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "internal_error",
            "Internal Server Error",
            "An unexpected internal error occurred",
            request
        );
    }

    private static ResponseEntity<MurabahaProblemDetails> build(
        HttpStatus status,
        String code,
        String title,
        String detail,
        HttpServletRequest request
    ) {
        String fapiId = request.getHeader("X-FAPI-Interaction-ID");
        MurabahaProblemDetails body = new MurabahaProblemDetails(
            URI.create(PROBLEM_BASE + code),
            title,
            status.value(),
            code,
            SecretRedactor.redact(detail),
            request.getRequestURI(),
            (fapiId == null || fapiId.isBlank()) ? null : fapiId
        );
        return ResponseEntity.status(status)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(body);
    }
}
