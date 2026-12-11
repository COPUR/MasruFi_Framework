package com.masrufi.framework.api.ai;

import com.masrufi.framework.api.murabaha.MurabahaProblemDetails;
import com.masrufi.framework.application.ai.AiAnalysisNotFoundException;
import com.masrufi.framework.application.service.IdempotencyConflictException;
import com.masrufi.framework.domain.murabaha.journey.MandateViolationException;
import com.masrufi.framework.infrastructure.security.Fapi2ControllerSecurityInterceptor;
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
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Translates AI Assistant exceptions into RFC 9457 Problem Details with security audit logging.
 */
@RestControllerAdvice(assignableTypes = AIAssistantRestController.class)
public class AiAssistantExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(AiAssistantExceptionHandler.class);
    private static final String PROBLEM_BASE = "https://problems.masrufi.example/msf/";

    @ExceptionHandler({AccessDeniedException.class, MandateViolationException.class})
    public ResponseEntity<MurabahaProblemDetails> handleForbidden(
        Exception ex,
        HttpServletRequest request
    ) {
        LOGGER.warn(
            "AI_SECURITY_ACCESS_DENIED path={} fapiInteractionId={} reason={}",
            request.getRequestURI(),
            Fapi2ControllerSecurityInterceptor.sanitizeForLog(request.getHeader("X-FAPI-Interaction-ID")),
            ex.getMessage()
        );
        return build(
            HttpStatus.FORBIDDEN,
            "forbidden",
            "Forbidden",
            "Actor lacks required role or ownership authority",
            request
        );
    }

    @ExceptionHandler(AiAnalysisNotFoundException.class)
    public ResponseEntity<MurabahaProblemDetails> handleNotFound(
        AiAnalysisNotFoundException ex,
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
            "AI_IDEMPOTENCY_CONFLICT path={} fapiInteractionId={}",
            request.getRequestURI(),
            Fapi2ControllerSecurityInterceptor.sanitizeForLog(request.getHeader("X-FAPI-Interaction-ID"))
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
        ConstraintViolationException.class,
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
        LOGGER.error("Unhandled exception in AIAssistantRestController", ex);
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
            detail,
            request.getRequestURI(),
            (fapiId == null || fapiId.isBlank()) ? null : fapiId
        );
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (Fapi2ControllerSecurityInterceptor.isValidUuid(fapiId)) {
            builder.header("X-FAPI-Interaction-ID", fapiId);
        }
        return builder.body(body);
    }
}
