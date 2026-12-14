package com.masrufi.framework.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Automatically validates idempotency headers ({@code Idempotency-Key} or {@code X-Idempotency-Key})
 * on mutating HTTP requests ({@code POST}, {@code PUT}, {@code PATCH}) across all FAPI-protected endpoints.
 */
@Component
public class Fapi2IdempotencyHeaderInterceptor implements HandlerInterceptor {

    private static final Logger LOGGER = LoggerFactory.getLogger(Fapi2IdempotencyHeaderInterceptor.class);
    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH");

    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    private final int maxIdempotencyKeyLength;

    public Fapi2IdempotencyHeaderInterceptor(ObjectMapper objectMapper) {
        this(objectMapper, (AuditService) null, new IdempotencyProperties());
    }

    @Autowired
    public Fapi2IdempotencyHeaderInterceptor(
        ObjectMapper objectMapper,
        ObjectProvider<AuditService> auditServiceProvider,
        ObjectProvider<IdempotencyProperties> idempotencyPropertiesProvider
    ) {
        this(
            objectMapper,
            auditServiceProvider != null ? auditServiceProvider.getIfAvailable() : null,
            idempotencyPropertiesProvider != null
                ? idempotencyPropertiesProvider.getIfAvailable(IdempotencyProperties::new)
                : new IdempotencyProperties()
        );
    }

    public Fapi2IdempotencyHeaderInterceptor(ObjectMapper objectMapper, AuditService auditService) {
        this(objectMapper, auditService, new IdempotencyProperties());
    }

    private Fapi2IdempotencyHeaderInterceptor(
        ObjectMapper objectMapper,
        AuditService auditService,
        IdempotencyProperties idempotencyProperties
    ) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.auditService = auditService;
        this.maxIdempotencyKeyLength = Objects.requireNonNull(
            idempotencyProperties,
            "idempotencyProperties must not be null"
        ).getMaxKeyLength();
    }

    @Override
    public boolean preHandle(
        HttpServletRequest request,
        HttpServletResponse response,
        Object handler
    ) throws Exception {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        String method = request.getMethod();
        if (method == null || !MUTATING_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            return true;
        }

        boolean enforced = Fapi2ControllerSecurityInterceptor.isApiPath(request.getRequestURI())
            || Fapi2ControllerSecurityInterceptor.hasAnnotation(handlerMethod, FAPISecured.class);
        if (!enforced) {
            return true;
        }

        String fapiId = request.getHeader("X-FAPI-Interaction-ID");
        String standardKey = request.getHeader("Idempotency-Key");
        String customKey = request.getHeader("X-Idempotency-Key");

        if (standardKey != null && customKey != null && !standardKey.equals(customKey)) {
            LOGGER.warn(
                "Conflicting idempotency headers rejected path={} fapiInteractionId={}",
                request.getRequestURI(),
                Fapi2ControllerSecurityInterceptor.sanitizeForLog(fapiId)
            );
            Fapi2ControllerSecurityInterceptor.recordViolation(
                auditService,
                request,
                "CONFLICTING_IDEMPOTENCY_HEADERS",
                "Idempotency-Key and X-Idempotency-Key headers must not have conflicting values",
                fapiId
            );
            Fapi2ControllerSecurityInterceptor.writeProblem(
                objectMapper,
                response,
                HttpStatus.BAD_REQUEST,
                "conflicting_idempotency_headers",
                "Bad Request",
                "Idempotency-Key and X-Idempotency-Key headers must not conflict",
                request.getRequestURI(),
                fapiId
            );
            return false;
        }

        String effectiveKey = standardKey != null ? standardKey : customKey;
        if (effectiveKey == null || effectiveKey.isBlank()) {
            LOGGER.warn(
                "Missing idempotency header rejected path={} fapiInteractionId={}",
                request.getRequestURI(),
                Fapi2ControllerSecurityInterceptor.sanitizeForLog(fapiId)
            );
            Fapi2ControllerSecurityInterceptor.recordViolation(
                auditService,
                request,
                "MISSING_IDEMPOTENCY_KEY",
                "Mutating FAPI requests require a non-blank Idempotency-Key or X-Idempotency-Key header",
                fapiId
            );
            Fapi2ControllerSecurityInterceptor.writeProblem(
                objectMapper,
                response,
                HttpStatus.BAD_REQUEST,
                "missing_idempotency_key",
                "Bad Request",
                "Mutating requests require a non-blank Idempotency-Key or X-Idempotency-Key header",
                request.getRequestURI(),
                fapiId
            );
            return false;
        }

        if (effectiveKey.length() > maxIdempotencyKeyLength
            || Fapi2ControllerSecurityInterceptor.containsIsoControl(effectiveKey)) {
            LOGGER.warn(
                "Invalid idempotency header rejected path={} fapiInteractionId={}",
                request.getRequestURI(),
                Fapi2ControllerSecurityInterceptor.sanitizeForLog(fapiId)
            );
            Fapi2ControllerSecurityInterceptor.recordViolation(
                auditService,
                request,
                "INVALID_IDEMPOTENCY_KEY",
                "Idempotency key header failed length or control-character validation",
                fapiId
            );
            Fapi2ControllerSecurityInterceptor.writeProblem(
                objectMapper,
                response,
                HttpStatus.BAD_REQUEST,
                "invalid_idempotency_key",
                "Bad Request",
                "Idempotency key must be at most 128 characters and free of control chars",
                request.getRequestURI(),
                fapiId
            );
            return false;
        }

        Fapi2SecurityContext updatedContext = Fapi2SecurityContext.fromRequest(request)
            .map(ctx -> ctx.withIdempotencyKey(effectiveKey))
            .orElseGet(() -> new Fapi2SecurityContext(
                fapiId,
                request.getHeader("X-FAPI-Auth-Date"),
                request.getHeader("X-FAPI-Customer-IP-Address"),
                effectiveKey,
                null,
                false
            ));
        request.setAttribute(Fapi2SecurityContext.REQUEST_ATTRIBUTE, updatedContext);
        return true;
    }
}
