package com.masrufi.framework.api.loan;

import com.masrufi.framework.api.murabaha.MurabahaProblemDetails;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.application.service.LoanNotFoundException;
import com.masrufi.framework.application.service.PaymentValidationException;
import com.masrufi.framework.application.service.UnauthorizedLoanAccessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Translates hexagonal {@link LoanController} exceptions into RFC 9457 Problem Details
 * with security audit logging.
 */
@RestControllerAdvice(assignableTypes = LoanController.class)
public class LoanExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(LoanExceptionHandler.class);
    private static final String PROBLEM_BASE = "https://problems.masrufi.example/msf/";

    @ExceptionHandler({AccessDeniedException.class, UnauthorizedLoanAccessException.class})
    public ResponseEntity<MurabahaProblemDetails> handleForbidden(
        Exception ex,
        HttpServletRequest request
    ) {
        LOGGER.warn(
            "LOAN_SECURITY_ACCESS_DENIED path={} fapiInteractionId={} reason={}",
            request.getRequestURI(),
            sanitizeForLog(request.getHeader("X-FAPI-Interaction-ID")),
            ex.getMessage()
        );
        return build(
            HttpStatus.FORBIDDEN,
            "forbidden",
            "Forbidden",
            "Actor lacks required role or loan ownership authority",
            request
        );
    }

    @ExceptionHandler(LoanNotFoundException.class)
    public ResponseEntity<MurabahaProblemDetails> handleNotFound(
        LoanNotFoundException ex,
        HttpServletRequest request
    ) {
        return build(HttpStatus.NOT_FOUND, "resource_not_found", "Resource Not Found", ex.getMessage(), request);
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<MurabahaProblemDetails> handleIdempotencyConflict(
        IdempotencyConflictException ex,
        HttpServletRequest request
    ) {
        LOGGER.warn(
            "LOAN_IDEMPOTENCY_CONFLICT path={} fapiInteractionId={}",
            request.getRequestURI(),
            sanitizeForLog(request.getHeader("X-FAPI-Interaction-ID"))
        );
        return build(HttpStatus.CONFLICT, "idempotency_conflict", "Idempotency Conflict", ex.getMessage(), request);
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
        PaymentValidationException.class,
        ConstraintViolationException.class,
        MissingRequestHeaderException.class,
        MissingServletRequestParameterException.class,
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
        LOGGER.error("Unhandled exception in LoanController", ex);
        return build(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "internal_error",
            "Internal Server Error",
            "Unexpected server error",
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
            detail,
            request.getRequestURI(),
            (fapiId == null || fapiId.isBlank()) ? null : fapiId
        );
        return ResponseEntity.status(status)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(body);
    }

    private static String sanitizeForLog(String value) {
        if (value == null || value.isBlank()) {
            return "none";
        }
        return value.replaceAll("[\\r\\n\\t]", "_");
    }
}
