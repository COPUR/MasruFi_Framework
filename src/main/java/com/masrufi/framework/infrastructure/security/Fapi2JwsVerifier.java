package com.masrufi.framework.infrastructure.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.net.URI;

/**
 * Cryptographic verifier for FAPI 2.0 sender-constrained Bearer JWTs (RS256/ES256)
 * and RFC 9449 DPoP proofs (RFC 7638 JWK thumbprint + ath + bounded jti replay prevention).
 */
public class Fapi2JwsVerifier {

    private static final Set<String> ALLOWED_ALGS = Set.of("RS256", "ES256");
    private static final Set<String> FORBIDDEN_PRIVATE_JWK_FIELDS = Set.of(
        "d", "p", "q", "dp", "dq", "qi", "oth", "k"
    );
    private static final int MIN_RSA_BITS = 2048;

    public record VerifiedAccessToken(
        String subject,
        List<String> roles,
        String cnfJkt,
        String accessTokenHash
    ) {}

    private final ObjectMapper objectMapper;
    private final Fapi2SecurityProperties properties;
    private final Clock clock;
    private final Map<String, PublicKey> trustedPublicKeys;
    private final Map<String, Instant> replayedJtis;

    public Fapi2JwsVerifier(
        ObjectMapper objectMapper,
        Fapi2SecurityProperties properties,
        Clock clock
    ) {
        this(objectMapper, properties, clock, Map.of());
    }

    public Fapi2JwsVerifier(
        ObjectMapper objectMapper,
        Fapi2SecurityProperties properties,
        Clock clock,
        Map<String, PublicKey> additionalPublicKeys
    ) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        Map<String, PublicKey> merged = new LinkedHashMap<>(
            parseConfiguredPublicKeys(properties.getPublicKeysJson(), objectMapper)
        );
        if (additionalPublicKeys != null) {
            merged.putAll(additionalPublicKeys);
        }
        this.trustedPublicKeys = Map.copyOf(merged);
        int maxEntries = Math.max(100, properties.getJtiCacheMaxEntries());
        this.replayedJtis = new LinkedHashMap<>(256, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Instant> eldest) {
                return size() > maxEntries;
            }
        };
    }

    public VerifiedAccessToken verifyBearerJwt(String token) {
        if (trustedPublicKeys.isEmpty()) {
            throw new IllegalArgumentException("No FAPI2 trusted public keys configured");
        }
        String[] parts = splitJwtParts(token, "Bearer JWT");
        JsonNode header = decodeJsonPart(parts[0], "JWT header");
        String alg = header.path("alg").asText("");
        if (!ALLOWED_ALGS.contains(alg)) {
            throw new IllegalArgumentException("Unsupported or forbidden JWT alg: " + alg);
        }
        if ("dpop+jwt".equalsIgnoreCase(header.path("typ").asText(""))) {
            throw new IllegalArgumentException("DPoP proof cannot be used as Bearer access token");
        }
        String kid = header.path("kid").asText("");
        if (kid.isBlank()) {
            throw new IllegalArgumentException("Bearer JWT missing key identifier (kid)");
        }
        PublicKey verificationKey = trustedPublicKeys.get(kid);
        if (verificationKey == null) {
            throw new IllegalArgumentException("Unknown JWT kid: " + kid);
        }
        verifySignature(alg, verificationKey, parts[0] + "." + parts[1], parts[2], "Bearer JWT");

        JsonNode claims = decodeJsonPart(parts[1], "JWT claims");
        Instant now = clock.instant();
        validateIssuerAndAudience(claims);
        validateTimestamps(claims, now);

        String subject = claims.path("sub").asText("");
        if (subject.isBlank()) {
            throw new IllegalArgumentException("Bearer JWT missing subject");
        }
        List<String> roles = extractRoles(claims);
        if (roles.isEmpty()) {
            throw new IllegalArgumentException("Bearer JWT contains no authorized roles");
        }
        String cnfJkt = claims.path("cnf").path("jkt").asText("");
        if (cnfJkt.isBlank()) {
            throw new IllegalArgumentException("Bearer JWT missing sender-constrained cnf.jkt binding");
        }
        String ath = computeSha256Base64Url(token.getBytes(StandardCharsets.US_ASCII));
        return new VerifiedAccessToken(subject, roles, cnfJkt, ath);
    }

    public void verifyDpopProof(
        String dpopHeader,
        String expectedMethod,
        String expectedCanonicalUri,
        VerifiedAccessToken accessToken
    ) {
        String[] parts = splitJwtParts(dpopHeader, "DPoP proof");
        JsonNode header = decodeJsonPart(parts[0], "DPoP header");
        String typ = header.path("typ").asText("");
        if (!"dpop+jwt".equalsIgnoreCase(typ)) {
            throw new IllegalArgumentException("Invalid DPoP typ header");
        }
        String alg = header.path("alg").asText("");
        if (!ALLOWED_ALGS.contains(alg)) {
            throw new IllegalArgumentException("Unsupported DPoP alg: " + alg);
        }
        JsonNode jwkNode = header.path("jwk");
        if (!jwkNode.isObject()) {
            throw new IllegalArgumentException("DPoP proof missing embedded jwk");
        }
        PublicKey dpopKey = parsePublicJwk(jwkNode);
        verifySignature(alg, dpopKey, parts[0] + "." + parts[1], parts[2], "DPoP proof");

        String actualJkt = computeJwkThumbprint(jwkNode);
        if (!constantTimeEquals(actualJkt, accessToken.cnfJkt())) {
            throw new IllegalArgumentException("DPoP key thumbprint does not match token cnf.jkt");
        }

        JsonNode claims = decodeJsonPart(parts[1], "DPoP claims");
        String htm = claims.path("htm").asText("");
        if (!Objects.equals(expectedMethod, htm)) {
            throw new IllegalArgumentException("DPoP htm mismatch");
        }
        String htu = claims.path("htu").asText("");
        if (!isMatchingCanonicalHtu(htu, expectedCanonicalUri)) {
            throw new IllegalArgumentException("DPoP htu mismatch");
        }

        Instant now = clock.instant();
        JsonNode iatNode = claims.path("iat");
        if (!iatNode.isNumber()) {
            throw new IllegalArgumentException("DPoP proof missing numeric iat");
        }
        Instant iat = Instant.ofEpochSecond(iatNode.asLong());
        if (iat.isAfter(now.plus(properties.getClockSkew()))
            || iat.isBefore(now.minus(properties.getDpopMaxAge()).minus(properties.getClockSkew()))) {
            throw new IllegalArgumentException("DPoP proof iat outside acceptable freshness window");
        }

        String ath = claims.path("ath").asText("");
        if (ath.isBlank() || !constantTimeEquals(ath, accessToken.accessTokenHash())) {
            throw new IllegalArgumentException("DPoP ath does not match access token hash");
        }

        String jti = claims.path("jti").asText("");
        if (jti.isBlank()) {
            throw new IllegalArgumentException("DPoP proof missing jti");
        }
        recordNonReplayedJti(actualJkt + ":" + jti, now);
    }

    private void recordNonReplayedJti(String cacheKey, Instant now) {
        Instant expiresAt = now.plus(properties.getDpopMaxAge()).plus(properties.getClockSkew());
        synchronized (replayedJtis) {
            Iterator<Map.Entry<String, Instant>> it = replayedJtis.entrySet().iterator();
            while (it.hasNext()) {
                if (!now.isBefore(it.next().getValue())) {
                    it.remove();
                } else {
                    break;
                }
            }
            Instant existingExpiry = replayedJtis.get(cacheKey);
            if (existingExpiry != null && now.isBefore(existingExpiry)) {
                throw new IllegalArgumentException("DPoP jti replay detected");
            }
            replayedJtis.put(cacheKey, expiresAt);
        }
    }

    private void validateIssuerAndAudience(JsonNode claims) {
        String issuer = claims.path("iss").asText("");
        if (!Objects.equals(properties.getIssuer(), issuer)) {
            throw new IllegalArgumentException("Bearer JWT issuer mismatch");
        }
        String expectedAudience = properties.getAudience();
        JsonNode audNode = claims.path("aud");
        boolean audMatches = false;
        if (audNode.isTextual()) {
            audMatches = Objects.equals(expectedAudience, audNode.asText());
        } else if (audNode.isArray()) {
            for (JsonNode item : audNode) {
                if (item.isTextual() && Objects.equals(expectedAudience, item.asText())) {
                    audMatches = true;
                    break;
                }
            }
        }
        if (!audMatches) {
            throw new IllegalArgumentException("Bearer JWT audience mismatch");
        }
    }

    private void validateTimestamps(JsonNode claims, Instant now) {
        JsonNode expNode = claims.path("exp");
        if (!expNode.isNumber()) {
            throw new IllegalArgumentException("Bearer JWT missing numeric exp");
        }
        Instant exp = Instant.ofEpochSecond(expNode.asLong());
        if (!exp.isAfter(now.minus(properties.getClockSkew()))) {
            throw new IllegalArgumentException("Bearer JWT expired");
        }
        JsonNode nbfNode = claims.path("nbf");
        if (!nbfNode.isMissingNode() && !nbfNode.isNull()) {
            if (!nbfNode.isNumber()) {
                throw new IllegalArgumentException("Bearer JWT nbf must be numeric");
            }
            Instant nbf = Instant.ofEpochSecond(nbfNode.asLong());
            if (now.plus(properties.getClockSkew()).isBefore(nbf)) {
                throw new IllegalArgumentException("Bearer JWT not yet valid");
            }
        }
        JsonNode iatNode = claims.path("iat");
        if (!iatNode.isMissingNode() && !iatNode.isNull()) {
            if (!iatNode.isNumber()) {
                throw new IllegalArgumentException("Bearer JWT iat must be numeric");
            }
            Instant iat = Instant.ofEpochSecond(iatNode.asLong());
            if (iat.isAfter(now.plus(properties.getClockSkew()))) {
                throw new IllegalArgumentException("Bearer JWT iat is in the future");
            }
        }
    }

    private static List<String> extractRoles(JsonNode claims) {
        List<String> roles = new ArrayList<>();
        for (JsonNode role : claims.path("roles")) {
            String roleName = role.asText("");
            if (!roleName.isBlank()) {
                roles.add(roleName.startsWith("ROLE_") ? roleName : "ROLE_" + roleName);
            }
        }
        return roles;
    }

    private static boolean isMatchingCanonicalHtu(String htu, String expectedCanonicalUri) {
        if (htu == null || htu.isBlank()) {
            return false;
        }
        try {
            URI parsed = URI.create(htu);
            if (parsed.getRawQuery() != null || parsed.getRawFragment() != null || parsed.getRawUserInfo() != null) {
                return false;
            }
            String normalized = normalizeHttpUri(parsed);
            return normalized.equals(expectedCanonicalUri);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public static String normalizeHttpUri(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        String portPart = (port == -1 || ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443))
            ? ""
            : ":" + port;
        String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) ? "/" : uri.getRawPath();
        return scheme + "://" + host + portPart + path;
    }

    private static String[] splitJwtParts(String token, String label) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Missing " + label);
        }
        String[] parts = token.trim().split("\\.", -1);
        if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
            throw new IllegalArgumentException("Malformed " + label);
        }
        return parts;
    }

    private JsonNode decodeJsonPart(String b64Part, String label) {
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(b64Part);
            return objectMapper.readTree(decoded);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid " + label + " encoding");
        }
    }

    private static void verifySignature(
        String alg,
        PublicKey key,
        String signingInput,
        String signatureB64,
        String label
    ) {
        try {
            byte[] sigBytes = Base64.getUrlDecoder().decode(signatureB64);
            Signature verifier;
            if ("RS256".equals(alg)) {
                if (!(key instanceof RSAPublicKey rsaKey) || rsaKey.getModulus().bitLength() < MIN_RSA_BITS) {
                    throw new IllegalArgumentException("RS256 requires RSA public key >= 2048 bits");
                }
                verifier = Signature.getInstance("SHA256withRSA");
            } else if ("ES256".equals(alg)) {
                if (!(key instanceof ECPublicKey) || sigBytes.length != 64) {
                    throw new IllegalArgumentException("ES256 requires P-256 EC key and 64-byte IEEE P1363 signature");
                }
                verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
            } else {
                throw new IllegalArgumentException("Unsupported algorithm: " + alg);
            }
            verifier.initVerify(key);
            verifier.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            if (!verifier.verify(sigBytes)) {
                throw new IllegalArgumentException(label + " cryptographic signature invalid");
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException(label + " signature verification failed", ex);
        }
    }

    private static Map<String, PublicKey> parseConfiguredPublicKeys(String json, ObjectMapper mapper) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode root = mapper.readTree(json);
            JsonNode keysNode = root.isArray() ? root : root.path("keys");
            if (!keysNode.isArray()) {
                throw new IllegalArgumentException("masrufi.security.fapi2.public-keys-json must be a JWK array or JWKS");
            }
            Map<String, PublicKey> map = new LinkedHashMap<>();
            for (JsonNode jwk : keysNode) {
                String kid = jwk.path("kid").asText("");
                if (kid.isBlank()) {
                    throw new IllegalArgumentException("Configured JWK missing kid");
                }
                map.put(kid, parsePublicJwk(jwk));
            }
            return Map.copyOf(map);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse masrufi.security.fapi2.public-keys-json", ex);
        }
    }

    public static PublicKey parsePublicJwk(JsonNode jwk) {
        for (String privateField : FORBIDDEN_PRIVATE_JWK_FIELDS) {
            if (jwk.has(privateField)) {
                throw new IllegalArgumentException("JWK must not contain private key field: " + privateField);
            }
        }
        String kty = jwk.path("kty").asText("");
        try {
            if ("RSA".equals(kty)) {
                String nStr = jwk.path("n").asText("");
                String eStr = jwk.path("e").asText("");
                if (nStr.isBlank() || eStr.isBlank()) {
                    throw new IllegalArgumentException("RSA JWK missing n or e");
                }
                BigInteger n = new BigInteger(1, Base64.getUrlDecoder().decode(nStr));
                BigInteger e = new BigInteger(1, Base64.getUrlDecoder().decode(eStr));
                RSAPublicKey rsaKey = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(n, e));
                if (rsaKey.getModulus().bitLength() < MIN_RSA_BITS) {
                    throw new IllegalArgumentException("RSA public key must be >= 2048 bits");
                }
                return rsaKey;
            }
            if ("EC".equals(kty)) {
                String crv = jwk.path("crv").asText("");
                String xStr = jwk.path("x").asText("");
                String yStr = jwk.path("y").asText("");
                if (!"P-256".equals(crv) || xStr.isBlank() || yStr.isBlank()) {
                    throw new IllegalArgumentException("Only P-256 EC JWKs with x/y coordinates are supported");
                }
                BigInteger x = new BigInteger(1, Base64.getUrlDecoder().decode(xStr));
                BigInteger y = new BigInteger(1, Base64.getUrlDecoder().decode(yStr));
                AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
                params.init(new ECGenParameterSpec("secp256r1"));
                ECParameterSpec ecSpec = params.getParameterSpec(ECParameterSpec.class);
                return KeyFactory.getInstance("EC")
                    .generatePublic(new ECPublicKeySpec(new ECPoint(x, y), ecSpec));
            }
            throw new IllegalArgumentException("Unsupported JWK kty: " + kty);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid JWK public key", ex);
        }
    }

    public static String computeJwkThumbprint(JsonNode jwk) {
        String kty = jwk.path("kty").asText("");
        String canonicalJson;
        if ("EC".equals(kty)) {
            String crv = jwk.path("crv").asText("");
            String x = jwk.path("x").asText("");
            String y = jwk.path("y").asText("");
            canonicalJson = "{\"crv\":\"" + crv + "\",\"kty\":\"EC\",\"x\":\"" + x + "\",\"y\":\"" + y + "\"}";
        } else if ("RSA".equals(kty)) {
            String e = jwk.path("e").asText("");
            String n = jwk.path("n").asText("");
            canonicalJson = "{\"e\":\"" + e + "\",\"kty\":\"RSA\",\"n\":\"" + n + "\"}";
        } else {
            throw new IllegalArgumentException("Unsupported JWK kty for RFC 7638 thumbprint: " + kty);
        }
        return computeSha256Base64Url(canonicalJson.getBytes(StandardCharsets.UTF_8));
    }

    public static String computeSha256Base64Url(byte[] input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(
            a.getBytes(StandardCharsets.UTF_8),
            b.getBytes(StandardCharsets.UTF_8)
        );
    }
}
