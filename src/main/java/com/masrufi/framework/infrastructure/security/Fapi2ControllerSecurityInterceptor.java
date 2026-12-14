package com.masrufi.framework.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.murabaha.MurabahaProblemDetails;
import com.masrufi.framework.application.audit.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.net.URI;
import java.util.Objects;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Automatically enforces FAPI 2.0 + RFC 9449 DPoP security contracts fail-closed across all
 * {@code /api/**} endpoints as well as any controller or method annotated with
 * {@link DPoPSecured} or {@link FAPISecured}.
 */
@Component
public class Fapi2ControllerSecurityInterceptor implements HandlerInterceptor {

    private static final Logger LOGGER = LoggerFactory.getLogger(Fapi2ControllerSecurityInterceptor.class);
    private static final String PROBLEM_BASE = "https://problems.masrufi.example/msf/";
    private static final Pattern CANONICAL_UUID = Pattern.compile(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );
    private static final Pattern NON_ZERO_TRACEPARENT = Pattern.compile(
        "^00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$"
    );

    private final ObjectMapper objectMapper;
    private final AuditService auditService;

    public Fapi2ControllerSecurityInterceptor(ObjectMapper objectMapper) {
        this(objectMapper, (AuditService) null);
    }

    @Autowired
    public Fapi2ControllerSecurityInterceptor(
        ObjectMapper objectMapper,
        ObjectProvider<AuditService> auditServiceProvider
    ) {
        this(objectMapper, auditServiceProvider != null ? auditServiceProvider.getIfAvailable() : null);
    }

    public Fapi2ControllerSecurityInterceptor(ObjectMapper objectMapper, AuditService auditService) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.auditService = auditService;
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

        boolean apiPath = isApiPath(request.getRequestURI());
        boolean dpopRequired = apiPath || hasAnnotation(handlerMethod, DPoPSecured.class);
        boolean fapiRequired = apiPath || hasAnnotation(handlerMethod, FAPISecured.class);
        if (!dpopRequired && !fapiRequired) {
            return true;
        }

        String fapiId = request.getHeader("X-FAPI-Interaction-ID");
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (dpopRequired) {
            String dpopHeader = request.getHeader("DPoP");
            if (authentication == null || !authentication.isAuthenticated() || dpopHeader == null || dpopHeader.isBlank()) {
                LOGGER.warn(
                    "DPoP security enforcement rejected request path={} fapiInteractionId={}",
                    request.getRequestURI(),
                    sanitizeForLog(fapiId)
                );
                recordViolation(
                    auditService,
                    request,
                    "INVALID_DPOP_PROOF",
                    "DPoP-bound authentication and DPoP proof header are required",
                    fapiId
                );
                writeProblem(
                    objectMapper,
                    response,
                    HttpStatus.UNAUTHORIZED,
                    "invalid_dpop_proof",
                    "Unauthorized",
                    "DPoP-bound authentication and DPoP proof header are required",
                    request.getRequestURI(),
                    fapiId
                );
                return false;
            }
        }

        String authDate = null;
        String customerIp = null;
        if (fapiRequired) {
            if (!isValidUuid(fapiId)) {
                LOGGER.warn(
                    "FAPI interaction header validation rejected request path={} fapiInteractionId={}",
                    request.getRequestURI(),
                    sanitizeForLog(fapiId)
                );
                recordViolation(
                    auditService,
                    request,
                    "INVALID_FAPI_INTERACTION_ID",
                    "X-FAPI-Interaction-ID header must be a valid UUID",
                    fapiId
                );
                writeProblem(
                    objectMapper,
                    response,
                    HttpStatus.BAD_REQUEST,
                    "invalid_fapi_interaction_id",
                    "Bad Request",
                    "X-FAPI-Interaction-ID header must be a valid UUID",
                    request.getRequestURI(),
                    fapiId
                );
                return false;
            }
            authDate = request.getHeader("X-FAPI-Auth-Date");
            if (authDate != null && (authDate.isBlank() || authDate.length() > 64 || containsIsoControl(authDate))) {
                recordViolation(
                    auditService,
                    request,
                    "INVALID_FAPI_AUTH_DATE",
                    "X-FAPI-Auth-Date header failed validation",
                    fapiId
                );
                writeProblem(
                    objectMapper,
                    response,
                    HttpStatus.BAD_REQUEST,
                    "invalid_fapi_auth_date",
                    "Bad Request",
                    "X-FAPI-Auth-Date header must be non-blank, at most 64 characters, and free of control chars",
                    request.getRequestURI(),
                    fapiId
                );
                return false;
            }
            customerIp = request.getHeader("X-FAPI-Customer-IP-Address");
            if (customerIp != null
                && (customerIp.isBlank() || customerIp.length() > 64 || containsIsoControl(customerIp))) {
                recordViolation(
                    auditService,
                    request,
                    "INVALID_FAPI_CUSTOMER_IP",
                    "X-FAPI-Customer-IP-Address header failed validation",
                    fapiId
                );
                writeProblem(
                    objectMapper,
                    response,
                    HttpStatus.BAD_REQUEST,
                    "invalid_fapi_customer_ip",
                    "Bad Request",
                    "X-FAPI-Customer-IP-Address header must be non-blank, at most 64 characters, and free of control chars",
                    request.getRequestURI(),
                    fapiId
                );
                return false;
            }
            response.setHeader("X-FAPI-Interaction-ID", fapiId);
        }

        String actorId = (authentication != null && authentication.getName() != null && !authentication.getName().isBlank())
            ? authentication.getName()
            : null;
        request.setAttribute(
            Fapi2SecurityContext.REQUEST_ATTRIBUTE,
            new Fapi2SecurityContext(fapiId, authDate, customerIp, null, actorId, dpopRequired)
        );
        return true;
    }

    static boolean isApiPath(String requestUri) {
        return requestUri != null && (requestUri.equals("/api") || requestUri.startsWith("/api/"));
    }

    static void recordViolation(
        AuditService auditService,
        HttpServletRequest request,
        String violationType,
        String detail,
        String fapiId
    ) {
        if (auditService == null) {
            return;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String actor = (auth != null && auth.getName() != null && !auth.getName().isBlank())
            ? auth.getName()
            : "anonymous";
        auditService.logSecurityViolation(
            violationType,
            detail + " path=" + request.getRequestURI(),
            actor,
            request.getHeader("X-FAPI-Customer-IP-Address"),
            fapiId,
            request.getHeader("User-Agent"),
            safeAuditTraceparent(request.getHeader("traceparent"))
        );
    }

    static <A extends Annotation> boolean hasAnnotation(HandlerMethod handlerMethod, Class<A> annotationType) {
        return AnnotatedElementUtils.hasAnnotation(handlerMethod.getMethod(), annotationType)
            || AnnotatedElementUtils.hasAnnotation(handlerMethod.getBeanType(), annotationType);
    }

    public static boolean isValidUuid(String value) {
        return value != null && CANONICAL_UUID.matcher(value).matches();
    }

    public static String sanitizeForLog(String value) {
        if (value == null || value.isBlank()) {
            return "none";
        }
        return value.replaceAll("[\\r\\n\\t]", "_");
    }

    static boolean containsIsoControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    static String safeAuditTraceparent(String candidate) {
        if (candidate != null && NON_ZERO_TRACEPARENT.matcher(candidate).matches()) {
            return candidate;
        }
        return null;
    }

    static void writeProblem(
        ObjectMapper objectMapper,
        HttpServletResponse response,
        HttpStatus status,
        String code,
        String title,
        String detail,
        String instance,
        String fapiId
    ) throws IOException {
        MurabahaProblemDetails problem = new MurabahaProblemDetails(
            URI.create(PROBLEM_BASE + code),
            title,
            status.value(),
            code,
            detail,
            instance,
            (fapiId == null || fapiId.isBlank()) ? null : fapiId
        );
        response.setStatus(status.value());
        if (isValidUuid(fapiId)) {
            response.setHeader("X-FAPI-Interaction-ID", fapiId);
        }
        if (status == HttpStatus.UNAUTHORIZED) {
            response.setHeader("WWW-Authenticate", "DPoP");
        }
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), problem);
    }
}
