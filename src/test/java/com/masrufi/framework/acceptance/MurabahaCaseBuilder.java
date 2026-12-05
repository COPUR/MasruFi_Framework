package com.masrufi.framework.acceptance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Fluent test-data builder using a fixed clock, deterministic IDs, and real RS256/ES256 FAPI 2.0 keys.
 */
public final class MurabahaCaseBuilder {

    public static final String ISSUER = "https://auth.masrufi.example";
    public static final String AUDIENCE = "https://api.masrufi.example";
    private static final String KID = "msf-acc-rsa-1";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock FIXED_CLOCK = Clock.fixed(MsfAcceptanceSpringConfig.FIXED_INSTANT, ZoneOffset.UTC);
    private static final KeyPair ISSUER_RSA_KEY = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair HUMAN_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();

    private String mandateId;
    private String customerId = "cust-msf-acc-01";
    private String assetName = "car";
    private long costPriceMinor = 10_000_000L;
    private long proposedMarkupMinor = 800_000L;
    private String currency = "AED";
    private int installmentCount = 24;
    private String shariaRuleVersion = "SB-MUR-2026.1";
    private String supplierRef = "sup-ae-901";
    private String assetAcquisitionRef = "acq-po-7788";
    private String humanSignerId = "human-signer-01";
    private String signatureReference = "pades-qes-9001";

    private MurabahaCaseBuilder() {}

    public static MurabahaCaseBuilder aMurabahaCase() {
        return new MurabahaCaseBuilder();
    }

    public MurabahaCaseBuilder mandateId(String mandateId) {
        this.mandateId = mandateId;
        return this;
    }

    public MurabahaCaseBuilder asset(String assetName) {
        this.assetName = assetName;
        return this;
    }

    public MurabahaCaseBuilder cost(String decimalAmount, String currency) {
        this.costPriceMinor = toMinor(decimalAmount);
        this.currency = currency;
        return this;
    }

    public MurabahaCaseBuilder markupMinor(long markupMinor) {
        this.proposedMarkupMinor = markupMinor;
        return this;
    }

    public MurabahaCaseBuilder installments(int installmentCount) {
        this.installmentCount = installmentCount;
        return this;
    }

    public MurabahaCaseBuilder shariaRuleVersion(String shariaRuleVersion) {
        this.shariaRuleVersion = shariaRuleVersion;
        return this;
    }

    public MurabahaCaseBuilder humanSignerId(String humanSignerId) {
        this.humanSignerId = humanSignerId;
        return this;
    }

    public String buildCreateRequestJson() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mandateId", mandateId);
        body.put("customerId", customerId);
        body.put("assetCategory", resolveAssetCategory(assetName));
        body.put("assetDescription", assetName);
        body.put("supplierRef", supplierRef);
        body.put("costPriceMinor", costPriceMinor);
        body.put("proposedMarkupMinor", proposedMarkupMinor);
        body.put("currency", currency);
        body.put("installmentCount", installmentCount);
        body.put("shariaRuleVersion", shariaRuleVersion);
        return toJson(body);
    }

    public String buildScreenRequestJson() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mandateId", mandateId);
        body.put("supplierOwnershipVerified", true);
        body.put("fixedNonCompoundingPrice", true);
        return toJson(body);
    }

    public String buildContractRequestJson() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mandateId", mandateId);
        body.put("assetAcquisitionRef", assetAcquisitionRef);
        return toJson(body);
    }

    public String buildHumanSignRequestJson(boolean approved) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("humanSignerId", humanSignerId);
        body.put("signatureReference", signatureReference);
        body.put("approved", approved);
        return toJson(body);
    }

    public String buildScheduleRequestJson() {
        LocalDate firstDueDate = LocalDate.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC).plusMonths(1);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mandateId", mandateId);
        body.put("firstDueDate", firstDueDate.toString());
        return toJson(body);
    }

    public String buildCreateMandateJson(
        String agentId,
        long perTxCapMinor,
        long dailyCapMinor,
        String mandateCurrency
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("agentId", agentId);
        body.put("customerId", customerId);
        body.put("scopes", List.of(
            "msf:murabaha:request",
            "msf:murabaha:screen",
            "msf:murabaha:contract",
            "msf:murabaha:schedule"
        ));
        body.put("maxFinancingMinor", perTxCapMinor);
        body.put("dailyAggregateCapMinor", dailyCapMinor);
        body.put("currency", mandateCurrency);
        body.put("allowedAssetCategories", List.of("COMMODITY", "EQUIPMENT", "REAL_ESTATE", "VEHICLE"));
        body.put("expiresAt", FIXED_CLOCK.instant().plus(365, ChronoUnit.DAYS).toString());
        return toJson(body);
    }

    public static void registerFapi2Properties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", MurabahaCaseBuilder::issuerJwksJson);
    }

    public static KeyPair dpopKeyForRole(String role) {
        if ("HUMAN_SIGNER".equals(role)) {
            return HUMAN_DPOP_KEY;
        }
        if ("SHARIA_AUDITOR".equals(role)) {
            return AUDITOR_DPOP_KEY;
        }
        return AGENT_DPOP_KEY;
    }

    public static String buildSignedJwt(String subject, String role, KeyPair dpopKeyPair) {
        try {
            Instant now = FIXED_CLOCK.instant();
            Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", KID);
            String cnfJkt = computeEcJwkThumbprint((ECPublicKey) dpopKeyPair.getPublic());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("iss", ISSUER);
            payload.put("aud", AUDIENCE);
            payload.put("sub", subject);
            payload.put("roles", List.of(role));
            payload.put("iat", now.getEpochSecond());
            payload.put("exp", now.plusSeconds(300).getEpochSecond());
            payload.put("cnf", Map.of("jkt", cnfJkt));

            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            String signingInput = enc.encodeToString(MAPPER.writeValueAsBytes(header))
                + "."
                + enc.encodeToString(MAPPER.writeValueAsBytes(payload));
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(ISSUER_RSA_KEY.getPrivate());
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + enc.encodeToString(signer.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign acceptance Bearer JWT", ex);
        }
    }

    public static String buildDpopProof(String htm, String htu, String accessToken, KeyPair dpopKeyPair) {
        try {
            ECPublicKey ecPub = (ECPublicKey) dpopKeyPair.getPublic();
            Map<String, Object> header = Map.of("typ", "dpop+jwt", "alg", "ES256", "jwk", ecPublicJwkMap(ecPub));
            Map<String, Object> payload = Map.of(
                "jti", UUID.randomUUID().toString(),
                "htm", htm,
                "htu", htu,
                "iat", FIXED_CLOCK.instant().getEpochSecond(),
                "ath", Fapi2JwsVerifier.computeSha256Base64Url(accessToken.getBytes(StandardCharsets.US_ASCII))
            );
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            String signingInput = enc.encodeToString(MAPPER.writeValueAsBytes(header))
                + "."
                + enc.encodeToString(MAPPER.writeValueAsBytes(payload));
            Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
            signer.initSign(dpopKeyPair.getPrivate());
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + enc.encodeToString(signer.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign acceptance DPoP proof", ex);
        }
    }

    public static long toMinor(String decimalAmount) {
        return new BigDecimal(decimalAmount).movePointRight(2).longValueExact();
    }

    public static String resolveAssetCategory(String assetName) {
        String lower = assetName == null ? "" : assetName.toLowerCase();
        if (lower.contains("car") || lower.contains("vehicle")) {
            return "VEHICLE";
        }
        return "COMMODITY";
    }

    public static String resolveRuleVersion(String rawVersion, String state) {
        if ("2026.1".equals(rawVersion) && "APPROVED".equalsIgnoreCase(state)) {
            return "SB-MUR-2026.1";
        }
        if ("2025.0".equals(rawVersion) && "DRAFT".equalsIgnoreCase(state)) {
            return "SB-MUR-2025.0-DRAFT";
        }
        return rawVersion.startsWith("SB-MUR-") ? rawVersion : "SB-MUR-" + rawVersion;
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey pub = (RSAPublicKey) ISSUER_RSA_KEY.getPublic();
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            Map<String, Object> jwk = Map.of(
                "kty", "RSA",
                "kid", KID,
                "alg", "RS256",
                "use", "sig",
                "n", enc.encodeToString(unsignedBytes(pub.getModulus())),
                "e", enc.encodeToString(unsignedBytes(pub.getPublicExponent()))
            );
            return MAPPER.writeValueAsString(Map.of("keys", List.of(jwk)));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize acceptance JWKS", ex);
        }
    }

    private static Map<String, Object> ecPublicJwkMap(ECPublicKey pub) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        return Map.of(
            "kty", "EC",
            "crv", "P-256",
            "x", enc.encodeToString(toFixed32Bytes(pub.getW().getAffineX())),
            "y", enc.encodeToString(toFixed32Bytes(pub.getW().getAffineY()))
        );
    }

    private static String computeEcJwkThumbprint(ECPublicKey pub) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String x = enc.encodeToString(toFixed32Bytes(pub.getW().getAffineX()));
        String y = enc.encodeToString(toFixed32Bytes(pub.getW().getAffineY()));
        String canonical = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" + x + "\",\"y\":\"" + y + "\"}";
        return Fapi2JwsVerifier.computeSha256Base64Url(canonical.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] toFixed32Bytes(BigInteger coordinate) {
        byte[] raw = unsignedBytes(coordinate);
        if (raw.length == 32) {
            return raw;
        }
        if (raw.length > 32) {
            return Arrays.copyOfRange(raw, raw.length - 32, raw.length);
        }
        byte[] padded = new byte[32];
        System.arraycopy(raw, 0, padded, 32 - raw.length, raw.length);
        return padded;
    }

    private static byte[] unsignedBytes(BigInteger value) {
        byte[] raw = value.toByteArray();
        if (raw.length > 1 && raw[0] == 0) {
            return Arrays.copyOfRange(raw, 1, raw.length);
        }
        return raw;
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            return gen.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate RSA keypair", ex);
        }
    }

    private static KeyPair generateEcKeyPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
            gen.initialize(new ECGenParameterSpec("secp256r1"));
            return gen.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate EC keypair", ex);
        }
    }

    private static String toJson(Map<String, Object> body) {
        try {
            return MAPPER.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize acceptance test payload", ex);
        }
    }
}
