package com.masrufi.framework.infrastructure.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Ephemeral local RS256 OIDC + RFC 9449 DPoP issuer, strictly restricted to loopback origins
 * when {@code masrufi.security.auth-mode=local-issuer}.
 */
@Service
public class LocalOidcIssuerService {

    public static final String LOCAL_KID = "msf-local-rsa-1";
    private static final long TOKEN_TTL_SECONDS = 600L;

    public record IssuedToken(
        String accessToken,
        String tokenType,
        long expiresIn,
        String subject,
        List<String> roles
    ) {}

    private final boolean enabled;
    private final LocalOidcProperties oidcProperties;
    private final Fapi2SecurityProperties fapi2Properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final KeyPair rsaKeyPair;

    @Autowired
    public LocalOidcIssuerService(
        LocalOidcProperties oidcProperties,
        Fapi2SecurityProperties fapi2Properties,
        ObjectMapper objectMapper,
        ObjectProvider<Clock> clockProvider
    ) {
        this(
            oidcProperties,
            fapi2Properties,
            objectMapper,
            clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC()
        );
    }

    public LocalOidcIssuerService(
        LocalOidcProperties oidcProperties,
        Fapi2SecurityProperties fapi2Properties,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this.oidcProperties = Objects.requireNonNull(oidcProperties, "oidcProperties must not be null");
        this.fapi2Properties = Objects.requireNonNull(fapi2Properties, "fapi2Properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");

        boolean localModeRequested = "local-issuer".equalsIgnoreCase(oidcProperties.getAuthMode());
        if (localModeRequested && !isLoopbackOrigin(oidcProperties.getPublicBaseUrl())) {
            throw new IllegalStateException(
                "local-issuer auth mode is forbidden for non-loopback PUBLIC_BASE_URL: "
                    + oidcProperties.getPublicBaseUrl()
            );
        }
        this.enabled = localModeRequested;
        this.rsaKeyPair = this.enabled ? generateRsaKeyPair() : null;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Map<String, PublicKey> getTrustedPublicKeys() {
        if (!enabled || rsaKeyPair == null) {
            return Map.of();
        }
        return Map.of(LOCAL_KID, rsaKeyPair.getPublic());
    }

    public Map<String, Object> getDiscoveryMetadata(String requestOrigin) {
        ensureEnabled();
        String base = resolveOrigin(requestOrigin);
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("issuer", fapi2Properties.getIssuer());
        doc.put("token_endpoint", base + "/oauth/token");
        doc.put("jwks_uri", base + "/jwks.json");
        doc.put("id_token_signing_alg_values_supported", List.of("RS256"));
        doc.put("dpop_signing_alg_values_supported", List.of("ES256"));
        return doc;
    }

    public Map<String, Object> getJwks() {
        ensureEnabled();
        RSAPublicKey rsa = (RSAPublicKey) rsaKeyPair.getPublic();
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "RSA");
        jwk.put("kid", LOCAL_KID);
        jwk.put("use", "sig");
        jwk.put("alg", "RS256");
        jwk.put("n", toBase64UrlUnsigned(rsa.getModulus()));
        jwk.put("e", toBase64UrlUnsigned(rsa.getPublicExponent()));
        return Map.of("keys", List.of(jwk));
    }

    public IssuedToken authenticateAndIssue(String username, String password, JsonNode dpopJwk) {
        ensureEnabled();
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new SecurityException("Missing operator credentials");
        }
        if (dpopJwk == null || !dpopJwk.isObject()) {
            throw new IllegalArgumentException("dpopJwk public key object is required");
        }
        // Validate public-only JWK and compute RFC 7638 thumbprint
        Fapi2JwsVerifier.parsePublicJwk(dpopJwk);
        String cnfJkt = Fapi2JwsVerifier.computeJwkThumbprint(dpopJwk);

        List<String> roles = authenticatePrincipal(username.trim(), password);
        Instant now = clock.instant();

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        header.put("kid", LOCAL_KID);

        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", fapi2Properties.getIssuer());
        claims.put("aud", fapi2Properties.getAudience());
        claims.put("sub", username.trim());
        claims.put("roles", roles);
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.getEpochSecond() + TOKEN_TTL_SECONDS);
        claims.put("cnf", Map.of("jkt", cnfJkt));

        String jwt = signRs256(header, claims);
        return new IssuedToken(jwt, "DPoP", TOKEN_TTL_SECONDS, username.trim(), roles);
    }

    private List<String> authenticatePrincipal(String username, String password) {
        LocalOidcProperties.LocalIssuer cfg = oidcProperties.getLocalIssuer();
        if (!cfg.getAgentUsername().isBlank()
            && !cfg.getAgentPassword().isBlank()
            && constantTimeEquals(username, cfg.getAgentUsername())
            && constantTimeEquals(password, cfg.getAgentPassword())) {
            return List.of("ROLE_MSF_AGENT", "ROLE_SHARIA_AUDITOR", "ROLE_LOAN_OFFICER");
        }
        if (!cfg.getSignerUsername().isBlank()
            && !cfg.getSignerPassword().isBlank()
            && constantTimeEquals(username, cfg.getSignerUsername())
            && constantTimeEquals(password, cfg.getSignerPassword())) {
            return List.of("ROLE_HUMAN_SIGNER", "ROLE_MSF_CUSTOMER", "ROLE_BORROWER");
        }
        throw new SecurityException("Invalid operator credentials");
    }

    private String signRs256(Map<String, Object> header, Map<String, Object> claims) {
        try {
            String h = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(objectMapper.writeValueAsString(header).getBytes(StandardCharsets.UTF_8));
            String p = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(objectMapper.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8));
            String signingInput = h + "." + p;
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(rsaKeyPair.getPrivate());
            sig.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sig.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign local OIDC JWT", ex);
        }
    }

    private String resolveOrigin(String requestOrigin) {
        if (isSafeLoopbackOrigin(requestOrigin)) {
            return requestOrigin.trim().replaceAll("/+$", "");
        }
        return oidcProperties.getPublicBaseUrl().replaceAll("/+$", "");
    }

    private void ensureEnabled() {
        if (!enabled) {
            throw new UnsupportedOperationException("Local OIDC issuer is disabled");
        }
    }

    static boolean isSafeLoopbackOrigin(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String trimmed = url.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isISOControl(c) || Character.isWhitespace(c)) {
                return false;
            }
        }
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                return false;
            }
            if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                return false;
            }
            String path = uri.getRawPath();
            if (path != null && !path.isEmpty() && !"/".equals(path)) {
                return false;
            }
            return isLoopbackOrigin(trimmed);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    static boolean isLoopbackOrigin(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            return "localhost".equals(host) || "127.0.0.1".equals(host) || "[::1]".equals(host) || "::1".equals(host);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(
            a.getBytes(StandardCharsets.UTF_8),
            b.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static String toBase64UrlUnsigned(BigInteger val) {
        byte[] bytes = val.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            return kpg.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to generate local OIDC RSA keypair", ex);
        }
    }
}
