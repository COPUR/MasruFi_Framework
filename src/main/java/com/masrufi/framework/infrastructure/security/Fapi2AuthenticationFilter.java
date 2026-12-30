package com.masrufi.framework.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.murabaha.MurabahaProblemDetails;
import com.masrufi.framework.application.audit.SecretRedactor;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier.VerifiedAccessToken;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Fail-closed FAPI 2.0 Bearer JWS + RFC 9449 DPoP + X-FAPI-Interaction-ID authentication filter
 * automatically protecting all /api/** endpoints.
 */
public class Fapi2AuthenticationFilter extends OncePerRequestFilter {

    private static final String PROBLEM_BASE = "https://problems.masrufi.example/msf/";

    private final ObjectMapper objectMapper;
    private final Fapi2JwsVerifier verifier;

    public Fapi2AuthenticationFilter(ObjectMapper objectMapper, Fapi2JwsVerifier verifier) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.verifier = Objects.requireNonNull(verifier, "verifier must not be null");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return true;
        }
        boolean protectedPath = Fapi2ControllerSecurityInterceptor.isApiPath(uri);
        return !protectedPath;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        try {
            String authHeader = request.getHeader("Authorization");
            String dpopHeader = request.getHeader("DPoP");
            String fapiId = request.getHeader("X-FAPI-Interaction-ID");
            String tenantIdHeader = request.getHeader("X-Tenant-Id");

            if (tenantIdHeader != null) {
                SecurityContextHolder.clearContext();
                writeProblem(
                    response,
                    HttpStatus.FORBIDDEN,
                    "unsolicited_tenant_header",
                    "Forbidden",
                    "Unsolicited or malformed X-Tenant-Id header is not permitted in single-institution mode",
                    request.getRequestURI(),
                    fapiId
                );
                return;
            }

            String token = extractAccessToken(authHeader);
            if (token == null) {
                writeProblem(
                    response,
                    HttpStatus.UNAUTHORIZED,
                    "missing_bearer_token",
                    "Unauthorized",
                    "Missing or invalid Bearer/DPoP Authorization header",
                    request.getRequestURI(),
                    fapiId
                );
                return;
            }
            if (dpopHeader == null || dpopHeader.isBlank()) {
                writeProblem(
                    response,
                    HttpStatus.UNAUTHORIZED,
                    "invalid_dpop_proof",
                    "Unauthorized",
                    "Missing DPoP proof header",
                    request.getRequestURI(),
                    fapiId
                );
                return;
            }

            VerifiedAccessToken accessToken;
            try {
                accessToken = verifier.verifyBearerJwt(token);
            } catch (IllegalArgumentException ex) {
                SecurityContextHolder.clearContext();
                writeProblem(
                    response,
                    HttpStatus.UNAUTHORIZED,
                    "invalid_bearer_token",
                    "Unauthorized",
                    ex.getMessage(),
                    request.getRequestURI(),
                    fapiId
                );
                return;
            }

            String canonicalRequestUri = resolveCanonicalRequestUri(request);
            try {
                verifier.verifyDpopProof(dpopHeader, request.getMethod(), canonicalRequestUri, accessToken);
            } catch (IllegalArgumentException ex) {
                SecurityContextHolder.clearContext();
                writeProblem(
                    response,
                    HttpStatus.UNAUTHORIZED,
                    "invalid_dpop_proof",
                    "Unauthorized",
                    ex.getMessage(),
                    request.getRequestURI(),
                    fapiId
                );
                return;
            }

            if (!isValidUuid(fapiId)) {
                writeProblem(
                    response,
                    HttpStatus.BAD_REQUEST,
                    "invalid_fapi_interaction_id",
                    "Bad Request",
                    "X-FAPI-Interaction-ID header must be a valid UUID",
                    request.getRequestURI(),
                    fapiId
                );
                return;
            }

            List<SimpleGrantedAuthority> authorities = accessToken.roles().stream()
                .map(SimpleGrantedAuthority::new)
                .toList();
            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                accessToken.subject(),
                null,
                authorities
            );
            SecurityContextHolder.getContext().setAuthentication(auth);
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String extractAccessToken(String authHeader) {
        if (authHeader == null) {
            return null;
        }
        if (authHeader.startsWith("Bearer ")) {
            String trimmed = authHeader.substring(7).trim();
            return trimmed.isEmpty() ? null : trimmed;
        }
        if (authHeader.startsWith("DPoP ")) {
            String trimmed = authHeader.substring(5).trim();
            return trimmed.isEmpty() ? null : trimmed;
        }
        return null;
    }

    private static String resolveCanonicalRequestUri(HttpServletRequest request) {
        URI raw = URI.create(request.getRequestURL().toString());
        return Fapi2JwsVerifier.normalizeHttpUri(raw);
    }

    private static boolean isValidUuid(String value) {
        return Fapi2ControllerSecurityInterceptor.isValidUuid(value);
    }

    private void writeProblem(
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
            SecretRedactor.redact(detail),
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
