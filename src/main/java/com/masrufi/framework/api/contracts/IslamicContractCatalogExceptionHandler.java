package com.masrufi.framework.api.contracts;

import com.masrufi.framework.api.murabaha.MurabahaProblemDetails;
import com.masrufi.framework.application.contracts.IslamicContractNotFoundException;
import com.masrufi.framework.infrastructure.security.Fapi2ControllerSecurityInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Translates contract catalog lookup and authorization failures into RFC 9457 Problem Details.
 */
@RestControllerAdvice(assignableTypes = IslamicContractCatalogController.class)
public class IslamicContractCatalogExceptionHandler {

    private static final String PROBLEM_BASE = "https://problems.masrufi.example/msf/";

    @ExceptionHandler(IslamicContractNotFoundException.class)
    public ResponseEntity<MurabahaProblemDetails> handleNotFound(
        IslamicContractNotFoundException ex,
        HttpServletRequest request
    ) {
        return build(HttpStatus.NOT_FOUND, "contract_not_found", "Contract Type Not Found", ex.getMessage(), request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<MurabahaProblemDetails> handleAccessDenied(
        AccessDeniedException ex,
        HttpServletRequest request
    ) {
        return build(HttpStatus.FORBIDDEN, "forbidden", "Forbidden", "Actor lacks required role", request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<MurabahaProblemDetails> handleBadRequest(
        IllegalArgumentException ex,
        HttpServletRequest request
    ) {
        return build(HttpStatus.BAD_REQUEST, "bad_request", "Bad Request", ex.getMessage(), request);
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
