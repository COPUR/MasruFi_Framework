package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.ProductFamilyBoundaryGuard;
import com.masrufi.framework.domain.murabaha.journey.ProductFamilyBoundaryViolationException;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManagerFactory;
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
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Integration + Layer 1 I/O budget tests for MSF-29 product-family boundary enforcement.
 */
@SpringBootTest
@AutoConfigureMockMvc
class MurabahaProductFamilyBoundaryIntegrationTest {

    private static final String TEST_KID = "boundary-it-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private MurabahaExceptionHandler exceptionHandler;

    @Value("${masrufi.product-family-boundary.io-budget.max-db-queries:10}")
    private int maxDbQueries;

    @Value("${masrufi.product-family-boundary.io-budget.max-latency-ms:500}")
    private long maxLatencyMs;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", MurabahaProductFamilyBoundaryIntegrationTest::issuerJwksJson);
        registry.add("masrufi.product-family-boundary.enabled", () -> "true");
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @Test
    void enforcesProductFamilyHeaderAndRejectsCrossFamilyHeaderWithinIoBudget() throws Exception {
        String agentId = "agent-fb-" + UUID.randomUUID().toString().substring(0, 8);
        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);

        // 1. Foreign X-Masrufi-Product-Family header on /api/v1/msf/** is rejected fail-closed with 0 DB queries
        String outboxPath = "/api/v1/msf/murabaha/outbox";
        String outboxHtu = "http://localhost" + outboxPath;
        stats.clear();
        long rejectStartNs = System.nanoTime();
        MvcResult rejected = mockMvc.perform(get(outboxPath)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", outboxHtu, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header(ProductFamilyBoundaryGuard.PRODUCT_FAMILY_HEADER, "OPF"))
            .andExpect(status().isForbidden())
            .andReturn();
        long rejectElapsedMs = (System.nanoTime() - rejectStartNs) / 1_000_000L;
        assertEquals(0L, stats.getPrepareStatementCount(), "Rejected cross-family call must execute 0 DB queries");
        assertTrue(rejected.getResponse().getContentAsString().contains("product_family_boundary_violation"));
        assertTrue(rejectElapsedMs <= maxLatencyMs, "Cross-family rejection exceeded latency budget: " + rejectElapsedMs);

        // 2. Valid MSF request emits X-Masrufi-Product-Family=MSF and stays within Layer 1 DB + latency budget
        String mandatesPath = "/api/v1/msf/mandates";
        String mandatesHtu = "http://localhost" + mandatesPath;
        String mandateBody = """
            {
              "agentId": "%s",
              "customerId": "cust-fb-1",
              "scopes": ["msf:murabaha:request"],
              "maxFinancingMinor": 20000000,
              "dailyAggregateCapMinor": 60000000,
              "currency": "AED",
              "allowedAssetCategories": ["VEHICLE"],
              "expiresAt": "%s"
            }
            """.formatted(agentId, Instant.now().plusSeconds(3600).toString());

        stats.clear();
        long startNs = System.nanoTime();
        mockMvc.perform(post(mandatesPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", mandatesHtu, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "fb-mnd-" + agentId)
                .header(ProductFamilyBoundaryGuard.PRODUCT_FAMILY_HEADER, "MSF")
                .content(mandateBody))
            .andExpect(status().isCreated())
            .andExpect(header().string(ProductFamilyBoundaryGuard.PRODUCT_FAMILY_HEADER, "MSF"));
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        long queryCount = stats.getPrepareStatementCount();
        assertTrue(queryCount <= maxDbQueries,
            "Expected <= " + maxDbQueries + " DB queries, observed " + queryCount);
        assertTrue(elapsedMs <= maxLatencyMs,
            "Expected latency <= " + maxLatencyMs + "ms, observed " + elapsedMs + "ms");

        assertTrue(
            meterRegistry.counter("msf.product_family_boundary.checks", "family", "MSF", "vector", "inbound_header").count() >= 2.0
        );
        assertTrue(
            meterRegistry.counter("msf.product_family_boundary.violations", "family", "MSF", "vector", "inbound_header").count() >= 1.0
        );

        // 3. Exception handler maps ProductFamilyBoundaryViolationException to 403 ProblemDetails
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/msf/murabaha/requests");
        req.addHeader("X-FAPI-Interaction-ID", UUID.randomUUID().toString());
        ResponseEntity<MurabahaProblemDetails> handled = exceptionHandler.handleProductFamilyBoundaryViolation(
            new ProductFamilyBoundaryViolationException("outbox_event", "Cross-family event blocked"),
            req
        );
        assertEquals(403, handled.getStatusCode().value());
        assertEquals("product_family_boundary_violation", handled.getBody().code());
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

    private static String b64uUnsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return b64u(bytes);
    }

    private static String b64uFixed32(BigInteger value) {
        byte[] raw = value.toByteArray();
        byte[] fixed = new byte[32];
        int srcPos = Math.max(0, raw.length - 32);
        int len = Math.min(raw.length, 32);
        System.arraycopy(raw, srcPos, fixed, 32 - len, len);
        return b64u(fixed);
    }

    private static String b64u(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
