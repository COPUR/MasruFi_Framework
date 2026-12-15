package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MurabahaMarkupImmutabilityIntegrationTest {

    private static final String TEST_KID = "markup-test-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";
    private static final KeyPair ISSUER_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair OTHER_AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair SIGNER_DPOP_KEY = generateEcKeyPair();

    @LocalServerPort
    private int port;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Value("${masrufi.murabaha.markup.io-budget.max-db-queries:14}")
    private int maxMarkupDbQueries;

    @Value("${masrufi.murabaha.markup.io-budget.max-latency-ms:500}")
    private long maxMarkupLatencyMs;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", MurabahaMarkupImmutabilityIntegrationTest::issuerJwksJson);
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @Test
    void allowsPreSignatureAmendmentWithinBudgetAndRejectsPostSignatureWith409AndAudit() throws Exception {
        String agentId = "agent-mk-" + UUID.randomUUID().toString().substring(0, 8);
        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String otherAgentToken = buildSignedJwt("agent-other-bola", List.of("MSF_AGENT"), OTHER_AGENT_DPOP_KEY);
        String signerToken = buildSignedJwt("human-signer-mk", List.of("HUMAN_SIGNER"), SIGNER_DPOP_KEY);

        try (HttpClient client = HttpClient.newHttpClient()) {
            // 1. Create mandate & Murabaha case
            String mandateBody = """
                {
                  "agentId": "%s",
                  "customerId": "cust-mk-1",
                  "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
                  "maxFinancingMinor": 13000000,
                  "dailyAggregateCapMinor": 13000000,
                  "currency": "AED",
                  "allowedAssetCategories": ["VEHICLE"],
                  "expiresAt": "%s"
                }
                """.formatted(agentId, Instant.now().plusSeconds(3600).toString());
            HttpResponse<String> mndResp = sendDpop(client, "POST", "/api/v1/msf/mandates", agentToken, AGENT_DPOP_KEY, "mnd-" + agentId, mandateBody);
            assertEquals(201, mndResp.statusCode(), mndResp.body());
            String mandateId = jsonMapper.readTree(mndResp.body()).path("mandateId").asText();

            // Prior request consumes 2,000,000 leaving 11,000,000 daily headroom; main request consumes 10,800,000 leaving 200,000
            String warmReq = """
                {
                  "mandateId": "%s",
                  "customerId": "cust-mk-1",
                  "assetCategory": "VEHICLE",
                  "assetDescription": "EV scooter",
                  "supplierRef": "sup-1",
                  "costPriceMinor": 1900000,
                  "proposedMarkupMinor": 100000,
                  "currency": "AED",
                  "installmentCount": 12,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId);
            assertEquals(201, sendDpop(client, "POST", "/api/v1/msf/murabaha/requests", agentToken, AGENT_DPOP_KEY, "warm-" + agentId, warmReq).statusCode());

            String reqBody = """
                {
                  "mandateId": "%s",
                  "customerId": "cust-mk-1",
                  "assetCategory": "VEHICLE",
                  "assetDescription": "EV sedan",
                  "supplierRef": "sup-1",
                  "costPriceMinor": 10000000,
                  "proposedMarkupMinor": 800000,
                  "currency": "AED",
                  "installmentCount": 12,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId);
            HttpResponse<String> reqResp = sendDpop(client, "POST", "/api/v1/msf/murabaha/requests", agentToken, AGENT_DPOP_KEY, "req-" + agentId, reqBody);
            assertEquals(201, reqResp.statusCode(), reqResp.body());
            String caseId = jsonMapper.readTree(reqResp.body()).path("caseId").asText();

            // 2. Unauthenticated -> 401; wrong role -> 403; BOLA other agent -> 403; negative markup -> 400
            HttpRequest unauthReq = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/msf/murabaha/requests/" + caseId + "/markup"))
                .header("Content-Type", "application/json")
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "unauth-" + agentId)
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"mandateId\":\"" + mandateId + "\",\"newMarkupMinor\":850000}"))
                .build();
            assertEquals(401, client.send(unauthReq, HttpResponse.BodyHandlers.ofString()).statusCode());

            String preBody = "{\"mandateId\":\"" + mandateId + "\",\"newMarkupMinor\":850000}";
            assertEquals(403, sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", signerToken, SIGNER_DPOP_KEY, "wrong-role-" + agentId, preBody).statusCode());
            assertEquals(403, sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", otherAgentToken, OTHER_AGENT_DPOP_KEY, "bola-" + agentId, preBody).statusCode());
            assertEquals(400, sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", agentToken, AGENT_DPOP_KEY, "neg-" + agentId, "{\"mandateId\":\"" + mandateId + "\",\"newMarkupMinor\":-1}").statusCode());

            // 3. Pre-signature markup amendment succeeds within Layer 1 I/O budget and replays idempotently
            Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            stats.clear();
            long startNs = System.nanoTime();
            HttpResponse<String> amendResp = sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", agentToken, AGENT_DPOP_KEY, "amend-pre-" + agentId, preBody);
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            assertEquals(200, amendResp.statusCode(), amendResp.body());
            JsonNode amendedJson = jsonMapper.readTree(amendResp.body());
            assertEquals(850_000L, amendedJson.path("markupMinor").asLong());
            assertEquals(10_850_000L, amendedJson.path("totalSaleMinor").asLong());
            assertTrue(stats.getPrepareStatementCount() <= maxMarkupDbQueries, "Unexpected DB query count: " + stats.getPrepareStatementCount());
            assertTrue(elapsedMs <= maxMarkupLatencyMs, "Latency exceeded budget: " + elapsedMs);

            // Delta above remaining daily cap (150k remaining after 10.85M consumed out of 11.0M) fails cleanly; pre-sign decrease succeeds
            HttpResponse<String> capExceeded = sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", agentToken, AGENT_DPOP_KEY, "amend-cap-" + agentId, "{\"mandateId\":\"" + mandateId + "\",\"newMarkupMinor\":1100000}");
            assertEquals(403, capExceeded.statusCode(), capExceeded.body());

            HttpResponse<String> decreaseResp = sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", agentToken, AGENT_DPOP_KEY, "amend-dec-" + agentId, "{\"mandateId\":\"" + mandateId + "\",\"newMarkupMinor\":750000}");
            assertEquals(200, decreaseResp.statusCode(), decreaseResp.body());
            assertEquals(750_000L, jsonMapper.readTree(decreaseResp.body()).path("markupMinor").asLong());

            HttpResponse<String> restoreResp = sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", agentToken, AGENT_DPOP_KEY, "amend-rest-" + agentId, preBody);
            assertEquals(200, restoreResp.statusCode(), restoreResp.body());

            HttpResponse<String> replayResp = sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", agentToken, AGENT_DPOP_KEY, "amend-pre-" + agentId, preBody);
            assertEquals(200, replayResp.statusCode(), replayResp.body());
            assertEquals(850_000L, jsonMapper.readTree(replayResp.body()).path("markupMinor").asLong());

            HttpResponse<String> conflictIdem = sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", agentToken, AGENT_DPOP_KEY, "amend-pre-" + agentId, "{\"mandateId\":\"" + mandateId + "\",\"newMarkupMinor\":860000}");
            assertEquals(409, conflictIdem.statusCode(), conflictIdem.body());

            // 4. Screen -> Prepare Contract -> Reject Sharia maxMarkupBps (>25% = 2.6M on 10M cost) with 422 -> HITL Sign
            assertEquals(200, sendDpop(client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/screen", agentToken, AGENT_DPOP_KEY, "scr-" + agentId, "{\"mandateId\":\"" + mandateId + "\",\"supplierOwnershipVerified\":true,\"fixedNonCompoundingPrice\":true}").statusCode());
            assertEquals(200, sendDpop(client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/contract", agentToken, AGENT_DPOP_KEY, "ctr-" + agentId, "{\"mandateId\":\"" + mandateId + "\",\"assetAcquisitionRef\":\"acq-" + agentId + "\"}").statusCode());
            HttpResponse<String> shariaExceeded = sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", agentToken, AGENT_DPOP_KEY, "amend-bps-" + agentId, "{\"mandateId\":\"" + mandateId + "\",\"newMarkupMinor\":2600000}");
            assertEquals(422, shariaExceeded.statusCode(), shariaExceeded.body());
            assertEquals(200, sendDpop(client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/sign", signerToken, SIGNER_DPOP_KEY, "sgn-" + agentId, "{\"humanSignerId\":\"human-signer-mk\",\"signatureReference\":\"sig-mk-1\",\"approved\":true}").statusCode());

            // 5. Post-signature amendment fails with 409 price_locked_after_signature, keeps price intact, and emits DENIED audit event
            String postSignBody = "{\"mandateId\":\"" + mandateId + "\",\"newMarkupMinor\":900000}";
            HttpResponse<String> lockedResp = sendDpop(client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup", agentToken, AGENT_DPOP_KEY, "amend-post-" + agentId, postSignBody);
            assertEquals(409, lockedResp.statusCode(), lockedResp.body());
            assertTrue(lockedResp.headers().firstValue("Content-Type").orElse("").contains("application/problem+json"));
            assertEquals("price_locked_after_signature", jsonMapper.readTree(lockedResp.body()).path("code").asText());

            HttpResponse<String> fetched = sendDpop(client, "GET", "/api/v1/msf/murabaha/requests/" + caseId, agentToken, AGENT_DPOP_KEY, null, null);
            assertEquals(200, fetched.statusCode());
            assertEquals(850_000L, jsonMapper.readTree(fetched.body()).path("markupMinor").asLong());
            assertEquals(10_850_000L, jsonMapper.readTree(fetched.body()).path("totalSaleMinor").asLong());

            HttpResponse<String> outbox = sendDpop(client, "GET", "/api/v1/msf/murabaha/outbox?caseId=" + caseId, agentToken, AGENT_DPOP_KEY, null, null);
            assertEquals(200, outbox.statusCode());
            boolean sawAmendedEvent = false;
            boolean sawDeniedAudit = false;
            for (JsonNode ev : jsonMapper.readTree(outbox.body()).path("events")) {
                if ("evt.msf.murabaha.markup-amended.v1".equals(ev.path("ceType").asText())) {
                    sawAmendedEvent = true;
                }
                if ("evt.msf.murabaha.audit.v1".equals(ev.path("ceType").asText())
                    && ev.path("payloadJson").asText().contains("\"decisionStage\":\"AMEND_MARKUP\"")
                    && ev.path("payloadJson").asText().contains("\"outcome\":\"DENIED\"")) {
                    sawDeniedAudit = true;
                }
            }
            assertTrue(sawAmendedEvent, "Expected evt.msf.murabaha.markup-amended.v1 outbox event");
            assertTrue(sawDeniedAudit, "Expected DENIED AMEND_MARKUP audit outbox event");
        }
    }

    private HttpResponse<String> sendDpop(
        HttpClient client,
        String method,
        String path,
        String token,
        KeyPair dpopKey,
        String idempotencyKey,
        String body
    ) throws Exception {
        String url = "http://127.0.0.1:" + port + path;
        String htu = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "DPoP " + token)
            .header("DPoP", buildDpopProof(dpopKey, method, htu, token))
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString());
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.GET();
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String buildSignedJwt(String subject, List<String> roles, KeyPair dpopKey) throws Exception {
        Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", TEST_KID);
        long now = Instant.now().getEpochSecond();
        Map<String, Object> jwk = ecJwk((ECPublicKey) dpopKey.getPublic());
        String jkt = sha256Thumbprint(jwk);
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", ISSUER);
        claims.put("sub", subject);
        claims.put("aud", AUDIENCE);
        claims.put("iat", now);
        claims.put("exp", now + 300);
        claims.put("roles", roles);
        claims.put("cnf", Map.of("jkt", jkt));
        String encodedHeader = b64Url(jsonMapper.writeValueAsBytes(header));
        String encodedClaims = b64Url(jsonMapper.writeValueAsBytes(claims));
        String signingInput = encodedHeader + "." + encodedClaims;
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(ISSUER_KEY_PAIR.getPrivate());
        sig.update(signingInput.getBytes(StandardCharsets.UTF_8));
        return signingInput + "." + b64Url(sig.sign());
    }

    private String buildDpopProof(KeyPair dpopKey, String method, String htu, String accessToken) throws Exception {
        Map<String, Object> jwk = ecJwk((ECPublicKey) dpopKey.getPublic());
        Map<String, Object> header = Map.of("alg", "ES256", "typ", "dpop+jwt", "jwk", jwk);
        Map<String, Object> claims = Map.of(
            "jti", UUID.randomUUID().toString(),
            "htm", method,
            "htu", htu,
            "iat", Instant.now().getEpochSecond(),
            "ath", b64Url(sha256(accessToken.getBytes(StandardCharsets.UTF_8)))
        );
        String encodedHeader = b64Url(jsonMapper.writeValueAsBytes(header));
        String encodedClaims = b64Url(jsonMapper.writeValueAsBytes(claims));
        String signingInput = encodedHeader + "." + encodedClaims;
        byte[] der = signEs256(dpopKey, signingInput.getBytes(StandardCharsets.UTF_8));
        byte[] jws = derToP1363(der, 32);
        return signingInput + "." + b64Url(jws);
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey pub = (RSAPublicKey) ISSUER_KEY_PAIR.getPublic();
            Map<String, Object> key = Map.of(
                "kty", "RSA",
                "kid", TEST_KID,
                "alg", "RS256",
                "n", b64Url(unsignedBytes(pub.getModulus())),
                "e", b64Url(unsignedBytes(pub.getPublicExponent()))
            );
            return new ObjectMapper().writeValueAsString(Map.of("keys", List.of(key)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] signEs256(KeyPair keyPair, byte[] input) throws Exception {
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(keyPair.getPrivate());
        sig.update(input);
        return sig.sign();
    }

    private static byte[] derToP1363(byte[] der, int coordSize) {
        if (der.length == coordSize * 2) {
            return der;
        }
        int rLen = der[3] & 0xFF;
        int rOff = 4;
        int sLenPos = rOff + rLen + 1;
        int sLen = der[sLenPos] & 0xFF;
        int sOff = sLenPos + 1;
        byte[] out = new byte[coordSize * 2];
        copyUnsigned(der, rOff, rLen, out, 0, coordSize);
        copyUnsigned(der, sOff, sLen, out, coordSize, coordSize);
        return out;
    }

    private static void copyUnsigned(byte[] src, int srcOff, int srcLen, byte[] dst, int dstOff, int dstLen) {
        int trim = Math.max(0, srcLen - dstLen);
        int effectiveLen = Math.min(srcLen - trim, dstLen);
        System.arraycopy(src, srcOff + trim, dst, dstOff + (dstLen - effectiveLen), effectiveLen);
    }

    private static Map<String, Object> ecJwk(ECPublicKey pub) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("crv", "P-256");
        jwk.put("kty", "EC");
        jwk.put("x", b64Url(pad32(unsignedBytes(pub.getW().getAffineX()))));
        jwk.put("y", b64Url(pad32(unsignedBytes(pub.getW().getAffineY()))));
        return jwk;
    }

    private static String sha256Thumbprint(Map<String, Object> jwk) throws Exception {
        String canonical = new ObjectMapper().writeValueAsString(jwk);
        return b64Url(sha256(canonical.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] sha256(byte[] input) throws Exception {
        return java.security.MessageDigest.getInstance("SHA-256").digest(input);
    }

    private static byte[] pad32(byte[] raw) {
        if (raw.length == 32) {
            return raw;
        }
        byte[] out = new byte[32];
        System.arraycopy(raw, Math.max(0, raw.length - 32), out, Math.max(0, 32 - raw.length), Math.min(raw.length, 32));
        return out;
    }

    private static byte[] unsignedBytes(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] trimmed = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return bytes;
    }

    private static String b64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            return kpg.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static KeyPair generateEcKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(new ECGenParameterSpec("secp256r1"));
            return kpg.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
