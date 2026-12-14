package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.AgentKillSwitchProperties;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentKillSwitchIntegrationTest {

    private static final String TEST_KID = "ks-test-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";
    private static final KeyPair ISSUER_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();

    @LocalServerPort
    private int port;

    @Autowired
    private AgentKillSwitchProperties killSwitchProperties;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", AgentKillSwitchIntegrationTest::issuerJwksJson);
        registry.add("masrufi.kill-switch.enabled", () -> "true");
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @Test
    void enforcesRbacBlocksKilledAgentWithoutEmittingRequestedEventAndMeetsIoBudget() throws Exception {
        String agentId = "agent-ks-" + UUID.randomUUID().toString().substring(0, 8);
        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String auditorToken = buildSignedJwt("sharia-auditor-ks", List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);

        try (HttpClient client = HttpClient.newHttpClient()) {
            // 1. Create active mandate for the agent
            String mandateBody = """
                {
                  "agentId": "%s",
                  "customerId": "cust-ks-1",
                  "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
                  "maxFinancingMinor": 20000000,
                  "dailyAggregateCapMinor": 20000000,
                  "currency": "AED",
                  "allowedAssetCategories": ["car"],
                  "expiresAt": "%s"
                }
                """.formatted(agentId, Instant.now().plusSeconds(3600).toString());
            HttpResponse<String> mndResp = sendDpop(client, "POST", "/api/v1/msf/mandates", agentToken, AGENT_DPOP_KEY, "mnd-" + agentId, mandateBody);
            assertEquals(201, mndResp.statusCode(), mndResp.body());
            String mandateId = jsonMapper.readTree(mndResp.body()).path("mandateId").asText();

            // 2. MSF_AGENT cannot engage or release kill switch (403 Forbidden), can read GET status (200)
            HttpResponse<String> agentEngage = sendDpop(
                client,
                "POST",
                "/api/v1/msf/agents/" + agentId + "/kill-switch/engage",
                agentToken,
                AGENT_DPOP_KEY,
                "ks-unauth-" + agentId,
                "{\"reason\":\"Unauthorized attempt\"}"
            );
            assertEquals(403, agentEngage.statusCode(), agentEngage.body());

            HttpResponse<String> agentStatus = sendDpop(
                client,
                "GET",
                "/api/v1/msf/agents/" + agentId + "/kill-switch",
                agentToken,
                AGENT_DPOP_KEY,
                null,
                null
            );
            assertEquals(200, agentStatus.statusCode(), agentStatus.body());
            assertFalse(jsonMapper.readTree(agentStatus.body()).path("engaged").asBoolean());

            // 3. SHARIA_AUDITOR engages kill switch; engagedBy derived from JWT principal
            HttpResponse<String> engageResp = sendDpop(
                client,
                "POST",
                "/api/v1/msf/agents/" + agentId + "/kill-switch/engage",
                auditorToken,
                AUDITOR_DPOP_KEY,
                "ks-eng-" + agentId,
                "{\"reason\":\"Risk limit halt\"}"
            );
            assertEquals(200, engageResp.statusCode(), engageResp.body());
            JsonNode engagedJson = jsonMapper.readTree(engageResp.body());
            assertTrue(engagedJson.path("engaged").asBoolean());
            assertEquals("sharia-auditor-ks", engagedJson.path("engagedBy").asText());

            // 4. Engaged kill switch blocks POST /requests with 403 problem+json & zero requested events
            String murabahaBody = """
                {
                  "mandateId": "%s",
                  "customerId": "cust-ks-1",
                  "assetCategory": "car",
                  "assetDescription": "EV sedan",
                  "supplierRef": "sup-1",
                  "costPriceMinor": 10000000,
                  "proposedMarkupMinor": 800000,
                  "currency": "AED",
                  "installmentCount": 12,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId);
            Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            stats.clear();
            HttpResponse<String> blockedReq = sendDpop(
                client,
                "POST",
                "/api/v1/msf/murabaha/requests",
                agentToken,
                AGENT_DPOP_KEY,
                "req-blocked-" + agentId,
                murabahaBody
            );
            assertEquals(403, blockedReq.statusCode(), blockedReq.body());
            assertTrue(blockedReq.headers().firstValue("Content-Type").orElse("").contains("application/problem+json"));
            assertEquals("agent_kill_switch_engaged", jsonMapper.readTree(blockedReq.body()).path("code").asText());
            assertTrue(
                stats.getPrepareStatementCount() <= 2,
                "Blocked kill-switch check used unexpected queries: " + stats.getPrepareStatementCount()
            );

            HttpResponse<String> outboxResp = sendDpop(
                client,
                "GET",
                "/api/v1/msf/murabaha/outbox",
                auditorToken,
                AUDITOR_DPOP_KEY,
                null,
                null
            );
            assertEquals(200, outboxResp.statusCode());
            for (JsonNode ev : jsonMapper.readTree(outboxResp.body()).path("events")) {
                if (mandateId.equals(ev.path("mandateId").asText())) {
                    assertFalse("evt.msf.murabaha.requested.v1".equals(ev.path("ceType").asText()));
                }
            }

            // 5. SHARIA_AUDITOR releases kill switch; POST /requests succeeds within Layer 1 I/O budget
            HttpResponse<String> releaseResp = sendDpop(
                client,
                "POST",
                "/api/v1/msf/agents/" + agentId + "/kill-switch/release",
                auditorToken,
                AUDITOR_DPOP_KEY,
                "ks-rel-" + agentId,
                "{\"reason\":\"Cleared by auditor\"}"
            );
            assertEquals(200, releaseResp.statusCode(), releaseResp.body());
            assertFalse(jsonMapper.readTree(releaseResp.body()).path("engaged").asBoolean());

            stats.clear();
            long startNs = System.nanoTime();
            HttpResponse<String> okReq = sendDpop(
                client,
                "POST",
                "/api/v1/msf/murabaha/requests",
                agentToken,
                AGENT_DPOP_KEY,
                "req-ok-" + agentId,
                murabahaBody
            );
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            assertEquals(201, okReq.statusCode(), okReq.body());
            assertTrue(
                stats.getPrepareStatementCount() <= killSwitchProperties.getIoBudget().getMaxDbQueries(),
                "DB query count " + stats.getPrepareStatementCount() + " exceeded budget "
                    + killSwitchProperties.getIoBudget().getMaxDbQueries()
            );
            assertTrue(
                elapsedMs <= killSwitchProperties.getIoBudget().getMaxLatencyMs(),
                "Latency " + elapsedMs + "ms exceeded budget "
                    + killSwitchProperties.getIoBudget().getMaxLatencyMs() + "ms"
            );
        }
    }

    @Test
    void adminEngagesReleasesReEngagesAndEnforcesConflictAndAgentIdValidation() throws Exception {
        String agentId = "agent-adm-" + UUID.randomUUID().toString().substring(0, 8);
        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String adminToken = buildSignedJwt("platform-admin-ks", List.of("ADMIN"), AUDITOR_DPOP_KEY);
        String auditorToken = buildSignedJwt("sharia-auditor-ks", List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);

        try (HttpClient client = HttpClient.newHttpClient()) {
            // 1. Oversized agentId fails validation with 400 Bad Request
            String longId = "a".repeat(65);
            HttpResponse<String> invalidIdResp = sendDpop(
                client,
                "GET",
                "/api/v1/msf/agents/" + longId + "/kill-switch",
                adminToken,
                AUDITOR_DPOP_KEY,
                null,
                null
            );
            assertEquals(400, invalidIdResp.statusCode(), invalidIdResp.body());

            // 2. Active mandate for agent
            String mandateBody = """
                {
                  "agentId": "%s",
                  "customerId": "cust-ks-adm",
                  "scopes": ["msf:murabaha:request"],
                  "maxFinancingMinor": 20000000,
                  "dailyAggregateCapMinor": 50000000,
                  "currency": "AED",
                  "allowedAssetCategories": ["car"],
                  "expiresAt": "%s"
                }
                """.formatted(agentId, Instant.now().plusSeconds(3600).toString());
            HttpResponse<String> mndResp = sendDpop(client, "POST", "/api/v1/msf/mandates", agentToken, AGENT_DPOP_KEY, "mnd-" + agentId, mandateBody);
            assertEquals(201, mndResp.statusCode(), mndResp.body());
            String mandateId = jsonMapper.readTree(mndResp.body()).path("mandateId").asText();

            // 3. ADMIN engages kill switch and idempotency conflict (different reason, same key) returns 409
            String idemEngageKey = "ks-adm-eng-" + agentId;
            HttpResponse<String> engageResp = sendDpop(
                client,
                "POST",
                "/api/v1/msf/agents/" + agentId + "/kill-switch/engage",
                adminToken,
                AUDITOR_DPOP_KEY,
                idemEngageKey,
                "{\"reason\":\"Initial ADMIN halt\"}"
            );
            assertEquals(200, engageResp.statusCode(), engageResp.body());
            assertTrue(jsonMapper.readTree(engageResp.body()).path("engaged").asBoolean());

            HttpResponse<String> engageConflict = sendDpop(
                client,
                "POST",
                "/api/v1/msf/agents/" + agentId + "/kill-switch/engage",
                adminToken,
                AUDITOR_DPOP_KEY,
                idemEngageKey,
                "{\"reason\":\"Conflicting reason\"}"
            );
            assertEquals(409, engageConflict.statusCode(), engageConflict.body());

            // 4. ADMIN releases, then re-engages -> re-engaged switch blocks POST /requests with 403
            String idemReleaseKey = "ks-adm-rel-" + agentId;
            HttpResponse<String> releaseResp = sendDpop(
                client,
                "POST",
                "/api/v1/msf/agents/" + agentId + "/kill-switch/release",
                adminToken,
                AUDITOR_DPOP_KEY,
                idemReleaseKey,
                "{\"reason\":\"Cleared by ADMIN\"}"
            );
            assertEquals(200, releaseResp.statusCode(), releaseResp.body());
            assertFalse(jsonMapper.readTree(releaseResp.body()).path("engaged").asBoolean());

            HttpResponse<String> releaseConflict = sendDpop(
                client,
                "POST",
                "/api/v1/msf/agents/" + agentId + "/kill-switch/release",
                adminToken,
                AUDITOR_DPOP_KEY,
                idemReleaseKey,
                "{\"reason\":\"Conflicting release reason\"}"
            );
            assertEquals(409, releaseConflict.statusCode(), releaseConflict.body());

            HttpResponse<String> reEngageResp = sendDpop(
                client,
                "POST",
                "/api/v1/msf/agents/" + agentId + "/kill-switch/engage",
                adminToken,
                AUDITOR_DPOP_KEY,
                "ks-adm-reeng-" + agentId,
                "{\"reason\":\"Second ADMIN halt\"}"
            );
            assertEquals(200, reEngageResp.statusCode(), reEngageResp.body());
            assertTrue(jsonMapper.readTree(reEngageResp.body()).path("engaged").asBoolean());

            String murabahaBody = """
                {
                  "mandateId": "%s",
                  "customerId": "cust-ks-adm",
                  "assetCategory": "car",
                  "assetDescription": "EV sedan",
                  "supplierRef": "sup-1",
                  "costPriceMinor": 10000000,
                  "proposedMarkupMinor": 800000,
                  "currency": "AED",
                  "installmentCount": 12,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId);
            HttpResponse<String> reBlocked = sendDpop(
                client,
                "POST",
                "/api/v1/msf/murabaha/requests",
                agentToken,
                AGENT_DPOP_KEY,
                "req-reblocked-" + agentId,
                murabahaBody
            );
            assertEquals(403, reBlocked.statusCode(), reBlocked.body());

            // 5. Audit event carries actorType=ADMIN rather than hardcoded SHARIA_AUDITOR
            HttpResponse<String> outboxResp = sendDpop(
                client,
                "GET",
                "/api/v1/msf/murabaha/outbox",
                auditorToken,
                AUDITOR_DPOP_KEY,
                null,
                null
            );
            assertEquals(200, outboxResp.statusCode());
            boolean sawAdminAudit = false;
            for (JsonNode ev : jsonMapper.readTree(outboxResp.body()).path("events")) {
                if (agentId.equals(ev.path("mandateId").asText())
                    && "evt.msf.murabaha.audit.v1".equals(ev.path("ceType").asText())
                    && ev.path("payloadJson").asText().contains("\"actorType\":\"ADMIN\"")) {
                    sawAdminAudit = true;
                }
            }
            assertTrue(sawAdminAudit, "Expected audit event with actorType=ADMIN");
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
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "DPoP " + token)
            .header("DPoP", buildDpopProof(dpopKey, method, url, token))
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString());
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        if ("POST".equals(method)) {
            builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body));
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
            "ath", Fapi2JwsVerifier.computeSha256Base64Url(accessToken.getBytes(StandardCharsets.US_ASCII))
        );
        String signingInput = b64Url(jsonMapper.writeValueAsBytes(header)) + "." + b64Url(jsonMapper.writeValueAsBytes(claims));
        Signature sig = Signature.getInstance("SHA256withECDSAinP1363Format");
        sig.initSign(dpopKey.getPrivate());
        sig.update(signingInput.getBytes(StandardCharsets.UTF_8));
        return signingInput + "." + b64Url(sig.sign());
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey rsa = (RSAPublicKey) ISSUER_KEY_PAIR.getPublic();
            Map<String, Object> jwk = Map.of(
                "kty", "RSA",
                "kid", TEST_KID,
                "alg", "RS256",
                "use", "sig",
                "n", b64Url(unsignedBytes(rsa.getModulus())),
                "e", b64Url(unsignedBytes(rsa.getPublicExponent()))
            );
            return new ObjectMapper().writeValueAsString(Map.of("keys", List.of(jwk)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Map<String, Object> ecJwk(ECPublicKey pub) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("crv", "P-256");
        jwk.put("kty", "EC");
        jwk.put("x", b64Url(fixed32(pub.getW().getAffineX())));
        jwk.put("y", b64Url(fixed32(pub.getW().getAffineY())));
        return jwk;
    }

    private static String sha256Thumbprint(Map<String, Object> ecJwk) throws Exception {
        String canonical = new ObjectMapper().writeValueAsString(ecJwk);
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(canonical.getBytes(StandardCharsets.UTF_8));
        return b64Url(digest);
    }

    private static byte[] fixed32(BigInteger value) {
        byte[] raw = value.toByteArray();
        byte[] out = new byte[32];
        int srcPos = Math.max(0, raw.length - 32);
        int len = Math.min(32, raw.length);
        System.arraycopy(raw, srcPos, out, 32 - len, len);
        return out;
    }

    private static byte[] unsignedBytes(BigInteger value) {
        byte[] raw = value.toByteArray();
        if (raw.length > 1 && raw[0] == 0) {
            byte[] trimmed = new byte[raw.length - 1];
            System.arraycopy(raw, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return raw;
    }

    private static String b64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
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
}
