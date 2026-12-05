package com.masrufi.framework.infrastructure.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.murabaha.MurabahaProblemDetails;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Fail-closed FAPI2 Bearer + DPoP + X-FAPI-Interaction-ID authentication filter for /api/v1/msf/**.
 */
public class Fapi2AuthenticationFilter extends OncePerRequestFilter {

    private static final String PROBLEM_BASE = "https://problems.masrufi.example/msf/";

    private final ObjectMapper objectMapper;

    public Fapi2AuthenticationFilter(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || !uri.startsWith("/api/v1/msf/");
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");
        String dpopHeader = request.getHeader("DPoP");
        String fapiId = request.getHeader("X-FAPI-Interaction-ID");

        if (authHeader == null || !authHeader.startsWith("Bearer ") || authHeader.length() <= 7) {
            writeProblem(
                response,
                HttpStatus.UNAUTHORIZED,
                "missing_bearer_token",
                "Unauthorized",
                "Missing or invalid Bearer Authorization header",
                request.getRequestURI(),
                fapiId
            );
            return;
        }
        if (dpopHeader == null || !isValidJwtStructure(dpopHeader)) {
            writeProblem(
                response,
                HttpStatus.UNAUTHORIZED,
                "invalid_dpop_proof",
                "Unauthorized",
                "Missing or malformed DPoP proof header",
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

        String token = authHeader.substring(7).trim();
        try {
            UsernamePasswordAuthenticationToken auth = parseBearerAuthentication(token);
            SecurityContextHolder.getContext().setAuthentication(auth);
            filterChain.doFilter(request, response);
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
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private UsernamePasswordAuthenticationToken parseBearerAuthentication(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
            throw new IllegalArgumentException("Malformed JWT bearer token");
        }
        try {
            byte[] decodedPayload = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode claims = objectMapper.readTree(new String(decodedPayload, StandardCharsets.UTF_8));
            String subject = claims.path("sub").asText("");
            if (subject.isBlank()) {
                throw new IllegalArgumentException("Bearer token missing subject");
            }
            List<SimpleGrantedAuthority> authorities = new ArrayList<>();
            for (JsonNode role : claims.path("roles")) {
                String roleName = role.asText("");
                if (!roleName.isBlank()) {
                    String normalized = roleName.startsWith("ROLE_") ? roleName : "ROLE_" + roleName;
                    authorities.add(new SimpleGrantedAuthority(normalized));
                }
            }
            if (authorities.isEmpty()) {
                throw new IllegalArgumentException("Bearer token contains no authorized roles");
            }
            return new UsernamePasswordAuthenticationToken(subject, null, authorities);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Unable to decode bearer token claims");
        }
    }

    private static boolean isValidJwtStructure(String token) {
        String[] parts = token.trim().split("\\.");
        return parts.length == 3 && !parts[0].isBlank() && !parts[1].isBlank() && !parts[2].isBlank();
    }

    private static boolean isValidUuid(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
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
            detail,
            instance,
            (fapiId == null || fapiId.isBlank()) ? null : fapiId
        );
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), problem);
    }
}
