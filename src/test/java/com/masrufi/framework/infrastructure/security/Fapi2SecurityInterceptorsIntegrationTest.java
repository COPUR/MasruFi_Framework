package com.masrufi.framework.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.audit.SecurityAuditLogRecord;
import com.masrufi.framework.application.audit.SecurityAuditLogRepositoryPort;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class Fapi2SecurityInterceptorsIntegrationTest {

    private static final String TEST_KID = "interceptor-it-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SecurityAuditLogRepositoryPort auditLogRepository;

    @DynamicPropertySource
    static void configureFapi2Properties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", Fapi2SecurityInterceptorsIntegrationTest::issuerJwksJson);
    }

    @Test
    void enforcesAutomaticFapiInterceptorsAcrossMsfEndpointsWithoutBlockingHealthProbe() throws Exception {
        String actorId = "interceptor-agent-" + UUID.randomUUID().toString().substring(0, 8);
        String agentToken = buildSignedJwt(actorId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);

        // 1. Non-API health endpoint remains publicly accessible
        mockMvc.perform(get("/actuator/health"))
            .andExpect(status().isOk());

        // 2. Valid GET /api/v1/msf/murabaha/outbox receives automatic FAPI 2.0 response security headers
        String outboxHtu = "http://localhost/api/v1/msf/murabaha/outbox";
        String fapiGetId = UUID.randomUUID().toString();
        MvcResult okOutbox = mockMvc.perform(get("/api/v1/msf/murabaha/outbox")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", outboxHtu, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiGetId))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiGetId))
            .andExpect(header().string("Pragma", "no-cache"))
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(header().string("X-Frame-Options", "DENY"))
            .andExpect(header().string("Referrer-Policy", "no-referrer"))
            .andReturn();
        String cacheControl = okOutbox.getResponse().getHeader("Cache-Control");
        assertTrue(cacheControl != null && cacheControl.contains("no-store"));

        // 3. Invalid X-FAPI-Auth-Date on /api/v1/msf/** is automatically rejected by Fapi2ControllerSecurityInterceptor
        MvcResult badAuthDate = mockMvc.perform(get("/api/v1/msf/murabaha/outbox")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", outboxHtu, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-FAPI-Auth-Date", "   "))
            .andExpect(status().isBadRequest())
            .andReturn();
        assertTrue(badAuthDate.getResponse().getContentAsString().contains("invalid_fapi_auth_date"));

        // 4. Missing Idempotency-Key on mutating POST /api/v1/msf/mandates is automatically rejected & audited
        String mandatesHtu = "http://localhost/api/v1/msf/mandates";
        MvcResult missingIdem = mockMvc.perform(post("/api/v1/msf/mandates")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", mandatesHtu, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .content("{}"))
            .andExpect(status().isBadRequest())
            .andReturn();
        assertTrue(missingIdem.getResponse().getContentAsString().contains("missing_idempotency_key"));

        // 5. Conflicting Idempotency-Key and X-Idempotency-Key on POST /api/v1/msf/mandates -> 400
        MvcResult conflictingIdem = mockMvc.perform(post("/api/v1/msf/mandates")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", mandatesHtu, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-msf-1")
                .header("X-Idempotency-Key", "idem-msf-2")
                .content("{}"))
            .andExpect(status().isBadRequest())
            .andReturn();
        assertTrue(conflictingIdem.getResponse().getContentAsString().contains("conflicting_idempotency_headers"));

        List<SecurityAuditLogRecord> actorAudit = auditLogRepository.findByActorId(actorId);
        assertFalse(actorAudit.isEmpty());
        assertTrue(actorAudit.stream().anyMatch(r -> "INVALID_FAPI_AUTH_DATE".equals(r.eventType())));
        assertTrue(actorAudit.stream().anyMatch(r -> "MISSING_IDEMPOTENCY_KEY".equals(r.eventType())));
        assertTrue(actorAudit.stream().anyMatch(r -> "CONFLICTING_IDEMPOTENCY_HEADERS".equals(r.eventType())));
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey pub = (RSAPublicKey) ISSUER_KEY.getPublic();
            Map<String, Object> jwk = new LinkedHashMap<>();
            jwk.put("kty", "RSA");
            jwk.put("kid", TEST_KID);
            jwk.put("alg", "RS256");
            jwk.put("use", "sig");
            jwk.put("n", b64uUnsigned(pub.getModulus()));
            jwk.put("e", b64uUnsigned(pub.getPublicExponent()));
            return new ObjectMapper().writeValueAsString(Map.of("keys", List.of(jwk)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String buildSignedJwt(String subject, List<String> roles, KeyPair dpopKey) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", TEST_KID);
        Map<String, Object> dpopJwk = ecJwk((ECPublicKey) dpopKey.getPublic());
        String jkt = Fapi2JwsVerifier.computeJwkThumbprint(mapper.valueToTree(dpopJwk));
        Instant now = Instant.now();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", ISSUER);
        claims.put("aud", AUDIENCE);
        claims.put("sub", subject);
        claims.put("roles", roles);
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plusSeconds(300).getEpochSecond());
        claims.put("cnf", Map.of("jkt", jkt));

        String headerB64 = b64u(mapper.writeValueAsBytes(header));
        String claimsB64 = b64u(mapper.writeValueAsBytes(claims));
        String signingInput = headerB64 + "." + claimsB64;

        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(ISSUER_KEY.getPrivate());
        sig.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + b64u(sig.sign());
    }

    private static String buildDpopProof(String method, String htu, String accessToken, KeyPair dpopKey)
        throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("typ", "dpop+jwt");
        header.put("alg", "ES256");
        header.put("jwk", ecJwk((ECPublicKey) dpopKey.getPublic()));

        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("htm", method);
        claims.put("htu", htu);
        claims.put("iat", Instant.now().getEpochSecond());
        claims.put("ath", Fapi2JwsVerifier.computeSha256Base64Url(accessToken.getBytes(StandardCharsets.US_ASCII)));

        String headerB64 = b64u(mapper.writeValueAsBytes(header));
        String claimsB64 = b64u(mapper.writeValueAsBytes(claims));
        String signingInput = headerB64 + "." + claimsB64;

        Signature sig = Signature.getInstance("SHA256withECDSAinP1363Format");
        sig.initSign(dpopKey.getPrivate());
        sig.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + b64u(sig.sign());
    }

    private static Map<String, Object> ecJwk(ECPublicKey key) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("x", b64uFixed32(key.getW().getAffineX()));
        jwk.put("y", b64uFixed32(key.getW().getAffineY()));
        return jwk;
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            return gen.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static KeyPair generateEcKeyPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
            gen.initialize(new ECGenParameterSpec("secp256r1"));
            return gen.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String b64u(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String b64uUnsigned(BigInteger value) {
        byte[] raw = value.toByteArray();
        if (raw.length > 1 && raw[0] == 0) {
            raw = Arrays.copyOfRange(raw, 1, raw.length);
        }
        return b64u(raw);
    }

    private static String b64uFixed32(BigInteger value) {
        byte[] raw = value.toByteArray();
        byte[] out = new byte[32];
        int srcPos = Math.max(0, raw.length - 32);
        int len = Math.min(raw.length, 32);
        System.arraycopy(raw, srcPos, out, 32 - len, len);
        return b64u(out);
    }
}
