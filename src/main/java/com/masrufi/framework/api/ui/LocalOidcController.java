package com.masrufi.framework.api.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.infrastructure.security.LocalOidcIssuerService;
import com.masrufi.framework.infrastructure.security.LocalOidcIssuerService.IssuedToken;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Local OIDC discovery, JWKS, and DPoP-bound token endpoint active only in {@code AUTH_MODE=local-issuer}
 * on loopback origins.
 */
@RestController
public class LocalOidcController {

    public record LocalTokenRequest(
        @NotBlank String username,
        @NotBlank String password,
        @NotNull Map<String, Object> dpopJwk
    ) {}

    private final LocalOidcIssuerService issuerService;
    private final ObjectMapper objectMapper;

    public LocalOidcController(LocalOidcIssuerService issuerService) {
        this(issuerService, new ObjectMapper());
    }

    @Autowired
    public LocalOidcController(LocalOidcIssuerService issuerService, ObjectMapper objectMapper) {
        this.issuerService = Objects.requireNonNull(issuerService, "issuerService must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @GetMapping(path = "/.well-known/openid-configuration", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> discovery(HttpServletRequest request) {
        if (!issuerService.isEnabled()) {
            return ResponseEntity.notFound().build();
        }
        String host = request.getHeader("Host");
        String origin = (host != null && !host.isBlank()) ? request.getScheme() + "://" + host : null;
        return ResponseEntity.ok(issuerService.getDiscoveryMetadata(origin));
    }

    @GetMapping(path = "/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> jwks() {
        if (!issuerService.isEnabled()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(issuerService.getJwks());
    }

    @PostMapping(
        path = "/oauth/token",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Map<String, Object>> token(@Valid @RequestBody LocalTokenRequest request) {
        if (!issuerService.isEnabled()) {
            return ResponseEntity.notFound().build();
        }
        try {
            IssuedToken issued = issuerService.authenticateAndIssue(
                request.username(),
                request.password(),
                objectMapper.valueToTree(request.dpopJwk())
            );
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("access_token", issued.accessToken());
            body.put("token_type", issued.tokenType());
            body.put("expires_in", issued.expiresIn());
            body.put("subject", issued.subject());
            body.put("roles", issued.roles());
            return ResponseEntity.ok(body);
        } catch (SecurityException ex) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header("WWW-Authenticate", "DPoP")
                .body(Map.of("error", "invalid_client", "error_description", "Invalid operator credentials"));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest()
                .body(Map.of("error", "invalid_request", "error_description", ex.getMessage()));
        }
    }
}
