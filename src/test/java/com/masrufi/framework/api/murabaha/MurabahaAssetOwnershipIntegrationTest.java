package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.MurabahaAssetOwnershipProperties;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Integration, unit, and Layer 1 I/O budget tests for MSF-30: persisted financier asset ownership
 * verification prior to Murabaha contract preparation (bay' ma la yamlik prevention).
 */
@SpringBootTest
@AutoConfigureMockMvc
class MurabahaAssetOwnershipIntegrationTest {

    private static final String TEST_KID = "asset-own-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private MeterRegistry meterRegistry;

    @Value("${masrufi.murabaha.asset-ownership.io-budget.max-db-queries:14}")
    private int maxDbQueries;

    @Value("${masrufi.murabaha.asset-ownership.io-budget.max-latency-ms:500}")
    private long maxLatencyMs;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", MurabahaAssetOwnershipIntegrationTest::issuerJwksJson);
        registry.add("masrufi.murabaha.asset-ownership.enabled", () -> "true");
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @Test
    void enforcesFinancierAssetOwnershipBeforeContractPreparationWithinIoBudget() throws Exception {
        String agentId = "agent-own-" + UUID.randomUUID().toString().substring(0, 8);
        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);

        String mandateBody = """
            {
              "agentId": "%s",
              "customerId": "cust-own-1",
              "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract"],
              "maxFinancingMinor": 20000000,
              "dailyAggregateCapMinor": 60000000,
              "currency": "AED",
              "allowedAssetCategories": ["VEHICLE"],
              "expiresAt": "%s"
            }
            """.formatted(agentId, Instant.now().plusSeconds(3600).toString());
        MvcResult mndRes = postDpop(
            "/api/v1/msf/mandates", agentToken, "mnd-" + agentId, mandateBody
        ).andExpect(status().isCreated()).andReturn();
        String mandateId = jsonMapper.readTree(mndRes.getResponse().getContentAsString()).path("mandateId").asText();

        String reqBody = """
            {
              "mandateId": "%s",
              "customerId": "cust-own-1",
              "assetCategory": "VEHICLE",
              "assetDescription": "Electric Sedan",
              "supplierRef": "sup-own-1",
              "costPriceMinor": 10000000,
              "proposedMarkupMinor": 800000,
              "currency": "AED",
              "installmentCount": 24,
              "shariaRuleVersion": "SB-MUR-2026.1"
            }
            """.formatted(mandateId);
        MvcResult reqRes = postDpop(
            "/api/v1/msf/murabaha/requests", agentToken, "req-" + agentId, reqBody
        ).andExpect(status().isCreated()).andReturn();
        String caseId = jsonMapper.readTree(reqRes.getResponse().getContentAsString()).path("caseId").asText();

        String screenBody = """
            {
              "mandateId": "%s",
              "supplierOwnershipVerified": true,
              "fixedNonCompoundingPrice": true
            }
            """.formatted(mandateId);
        postDpop(
            "/api/v1/msf/murabaha/requests/" + caseId + "/screen", agentToken, "scr-" + agentId, screenBody
        ).andExpect(status().isOk());

        // 1. Contract preparation without recorded asset ownership -> 409 asset_ownership_required + DENIED audit
        MvcResult missingOwn = postDpop(
            "/api/v1/msf/murabaha/requests/" + caseId + "/contract",
            agentToken,
            "ctr-missing-" + agentId,
            "{\"mandateId\":\"" + mandateId + "\"}"
        ).andExpect(status().isConflict()).andReturn();
        assertTrue(missingOwn.getResponse().getContentAsString().contains("asset_ownership_required"));

        // 2. Explicitly recording financierOwned=false blocks /contract even if assetAcquisitionRef is supplied
        MvcResult unownedRes = postDpop(
            "/api/v1/msf/murabaha/requests/" + caseId + "/asset-ownership",
            agentToken,
            "own-false-" + agentId,
            "{\"mandateId\":\"" + mandateId + "\",\"financierOwned\":false,\"ownershipEvidenceRef\":\"pending-deed\"}"
        ).andExpect(status().isOk()).andReturn();
        JsonNode unownedJson = jsonMapper.readTree(unownedRes.getResponse().getContentAsString());
        assertFalse(unownedJson.path("financierAssetOwned").asBoolean());
        assertTrue(
            unownedJson.hasNonNull("assetOwnershipRecordedAt")
                && !unownedJson.path("assetOwnershipRecordedAt").asText().isBlank(),
            "Expected non-blank assetOwnershipRecordedAt"
        );

        MvcResult blockedEvenWithRef = postDpop(
            "/api/v1/msf/murabaha/requests/" + caseId + "/contract",
            agentToken,
            "ctr-denied-" + agentId,
            "{\"mandateId\":\"" + mandateId + "\",\"assetAcquisitionRef\":\"acq-bypass-attempt\"}"
        ).andExpect(status().isConflict()).andReturn();
        assertTrue(blockedEvenWithRef.getResponse().getContentAsString().contains("asset_ownership_required"));

        // 3. Record financierOwned=true + verify /contract succeeds within per-endpoint Layer 1 DB + latency budget
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();
        long ownershipStartNs = System.nanoTime();

        MvcResult ownedRes = postDpop(
            "/api/v1/msf/murabaha/requests/" + caseId + "/asset-ownership",
            agentToken,
            "own-true-" + agentId,
            "{\"mandateId\":\"" + mandateId + "\",\"financierOwned\":true,"
                + "\"assetAcquisitionRef\":\"acq-title-9001\",\"ownershipEvidenceRef\":\"bill-of-sale-9001\"}"
        ).andExpect(status().isOk()).andReturn();
        long ownershipElapsedMs = (System.nanoTime() - ownershipStartNs) / 1_000_000L;
        long ownershipQueries = stats.getPrepareStatementCount();
        assertTrue(ownershipQueries <= maxDbQueries,
            "POST /asset-ownership expected <= " + maxDbQueries + " DB queries, observed " + ownershipQueries);
        assertTrue(ownershipElapsedMs <= maxLatencyMs,
            "POST /asset-ownership expected <= " + maxLatencyMs + "ms, observed " + ownershipElapsedMs + "ms");

        JsonNode ownedJson = jsonMapper.readTree(ownedRes.getResponse().getContentAsString());
        assertTrue(ownedJson.path("financierAssetOwned").asBoolean());
        assertEquals("acq-title-9001", ownedJson.path("assetAcquisitionRef").asText());
        assertEquals("bill-of-sale-9001", ownedJson.path("assetOwnershipEvidenceRef").asText());

        stats.clear();
        long startNs = System.nanoTime();
        MvcResult preparedRes = postDpop(
            "/api/v1/msf/murabaha/requests/" + caseId + "/contract",
            agentToken,
            "ctr-ok-" + agentId,
            "{\"mandateId\":\"" + mandateId + "\"}"
        ).andExpect(status().isOk()).andReturn();
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        long queries = stats.getPrepareStatementCount();
        assertTrue(queries <= maxDbQueries, "POST /contract expected <= " + maxDbQueries + " DB queries, observed " + queries);
        assertTrue(elapsedMs <= maxLatencyMs, "POST /contract expected <= " + maxLatencyMs + "ms, observed " + elapsedMs + "ms");

        JsonNode preparedJson = jsonMapper.readTree(preparedRes.getResponse().getContentAsString());
        assertEquals("PENDING_HUMAN_SIGNATURE", preparedJson.path("status").asText());
        assertEquals("acq-title-9001", preparedJson.path("assetAcquisitionRef").asText());
        assertTrue(preparedJson.path("financierAssetOwned").asBoolean());
        assertEquals("bill-of-sale-9001", preparedJson.path("assetOwnershipEvidenceRef").asText());
        assertTrue(
            preparedJson.hasNonNull("assetOwnershipRecordedAt")
                && !preparedJson.path("assetOwnershipRecordedAt").asText().isBlank()
        );

        // 3b. Idempotent replays preserve financierAssetOwned, assetOwnershipEvidenceRef, and assetOwnershipRecordedAt
        MvcResult ownReplayRes = postDpop(
            "/api/v1/msf/murabaha/requests/" + caseId + "/asset-ownership",
            agentToken,
            "own-true-" + agentId,
            "{\"mandateId\":\"" + mandateId + "\",\"financierOwned\":true,"
                + "\"assetAcquisitionRef\":\"acq-title-9001\",\"ownershipEvidenceRef\":\"bill-of-sale-9001\"}"
        ).andExpect(status().isOk()).andReturn();
        JsonNode ownReplayJson = jsonMapper.readTree(ownReplayRes.getResponse().getContentAsString());
        assertTrue(ownReplayJson.path("financierAssetOwned").asBoolean());
        assertEquals("bill-of-sale-9001", ownReplayJson.path("assetOwnershipEvidenceRef").asText());
        assertEquals(
            ownedJson.path("assetOwnershipRecordedAt").asText(),
            ownReplayJson.path("assetOwnershipRecordedAt").asText()
        );

        MvcResult ctrReplayRes = postDpop(
            "/api/v1/msf/murabaha/requests/" + caseId + "/contract",
            agentToken,
            "ctr-ok-" + agentId,
            "{\"mandateId\":\"" + mandateId + "\"}"
        ).andExpect(status().isOk()).andReturn();
        JsonNode ctrReplayJson = jsonMapper.readTree(ctrReplayRes.getResponse().getContentAsString());
        assertTrue(ctrReplayJson.path("financierAssetOwned").asBoolean());
        assertEquals("bill-of-sale-9001", ctrReplayJson.path("assetOwnershipEvidenceRef").asText());
        assertEquals(
            preparedJson.path("assetOwnershipRecordedAt").asText(),
            ctrReplayJson.path("assetOwnershipRecordedAt").asText()
        );

        // 4. Verify outbox carries DENIED audit events and exactly one contract-prepared.v1
        String outboxPath = "/api/v1/msf/murabaha/outbox?caseId=" + caseId;
        MvcResult outboxRes = mockMvc.perform(get(outboxPath)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", "http://localhost/api/v1/msf/murabaha/outbox", agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode events = jsonMapper.readTree(outboxRes.getResponse().getContentAsString()).path("events");
        int preparedCount = 0;
        int deniedAuditCount = 0;
        for (JsonNode ev : events) {
            if ("evt.msf.murabaha.contract-prepared.v1".equals(ev.path("ceType").asText())) {
                preparedCount++;
            }
            if ("evt.msf.murabaha.audit.v1".equals(ev.path("ceType").asText())
                && ev.path("payloadJson").asText().contains("\"outcome\":\"DENIED\"")) {
                deniedAuditCount++;
            }
        }
        assertEquals(1, preparedCount);
        assertTrue(deniedAuditCount >= 2, "Expected DENIED audit events before ownership was confirmed");

        assertTrue(meterRegistry.counter("msf.murabaha.asset_ownership.checks").count() >= 3.0);
        assertTrue(meterRegistry.counter("msf.murabaha.asset_ownership.denied", "code", "asset_ownership_required").count() >= 2.0);
    }

    @Test
    void validatesAssetOwnershipPropertiesAndDomainGuards() {
        MurabahaAssetOwnershipProperties props = new MurabahaAssetOwnershipProperties();
        assertTrue(props.isEnabled());
        assertFalse(props.isRequirePriorStep());
        assertEquals(14, props.getIoBudget().getMaxDbQueries());
        assertEquals(500L, props.getIoBudget().getMaxLatencyMs());

        props.setEnabled(false);
        props.setRequirePriorStep(true);
        assertFalse(props.isEnabled());
        assertTrue(props.isRequirePriorStep());

        assertThrows(IllegalArgumentException.class, () -> props.setIoBudget(null));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxDbQueries(0));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxDbQueries(101));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxLatencyMs(9L));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxLatencyMs(10_001L));

        MurabahaFinancingCase unscreened = MurabahaFinancingCase.request(
            "mrb-own-dom-1", "mnd-1", "cust-1", "VEHICLE", "car", "sup-1",
            10_000_000L, 800_000L, "AED", 24, "SB-MUR-2026.1"
        );
        assertThrows(MurabahaStateConflictException.class, () ->
            unscreened.recordFinancierAssetOwnership(true, "acq-1", "deed-1", Instant.now())
        );

        MurabahaFinancingCase approved = MurabahaFinancingCase.rehydrate(
            "mrb-own-dom-2", "mnd-1", "cust-1", "VEHICLE", "car", "sup-1",
            10_000_000L, 800_000L, "AED", 24, "SB-MUR-2026.1",
            MurabahaCaseStatus.SHARIA_APPROVED, List.of("ok"), null, null, null, null, false,
            List.of(), null, null, 0L, false, null, 0, false, null, null, 0L
        );
        assertThrows(MurabahaStateConflictException.class, () ->
            approved.prepareContract("acq-1", true, true, Instant.now())
        );

        approved.recordFinancierAssetOwnership(true, null, "deed-only-ref", Instant.now());
        approved.prepareContract(null, true, true, Instant.now());
        assertEquals(MurabahaCaseStatus.PENDING_HUMAN_SIGNATURE, approved.getStatus());
        assertEquals("deed-only-ref", approved.getAssetAcquisitionRef());
    }

    private org.springframework.test.web.servlet.ResultActions postDpop(
        String path,
        String token,
        String idempotencyKey,
        String body
    ) throws Exception {
        String htu = "http://localhost" + path;
        return mockMvc.perform(post(path)
            .contentType(MediaType.APPLICATION_JSON)
            .header("Authorization", "DPoP " + token)
            .header("DPoP", buildDpopProof("POST", htu, token, AGENT_DPOP_KEY))
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
            .header("Idempotency-Key", idempotencyKey)
            .content(body));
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
