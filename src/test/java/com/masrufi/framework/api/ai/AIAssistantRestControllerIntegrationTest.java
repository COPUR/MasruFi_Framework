package com.masrufi.framework.api.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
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
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AIAssistantRestControllerIntegrationTest {

    private static final String TEST_KID = "ai-test-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair OFFICER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair OTHER_OFFICER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair UNDERWRITER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();

    @LocalServerPort
    private int port;

    @Autowired
    private OutboxPublishPort outboxPublisher;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureFapi2Properties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", AIAssistantRestControllerIntegrationTest::issuerJwksJson);
    }

    @Test
    void enforcesFapi2DpopHeadersRbacIdempotencyAuditAndBolaOnAiAssistantEndpoints() throws Exception {
        String officerToken = buildSignedJwt("loan-officer-01", List.of("LOAN_OFFICER"), OFFICER_DPOP_KEY);
        String otherOfficerToken = buildSignedJwt("loan-officer-99", List.of("LOAN_OFFICER"), OTHER_OFFICER_DPOP_KEY);
        String underwriterToken = buildSignedJwt("underwriter-01", List.of("UNDERWRITER"), UNDERWRITER_DPOP_KEY);
        String auditorToken = buildSignedJwt("sharia-auditor-01", List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);
        String msfAgentToken = buildSignedJwt("agent-01", List.of("MSF_AGENT"), OFFICER_DPOP_KEY);
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        String loanAppId = "LOAN-AI-" + UUID.randomUUID().toString().substring(0, 8);
        String validBody = """
            {
              "loanApplicationId": "%s",
              "analysisType": "COMPREHENSIVE",
              "includeRiskAssessment": true,
              "includeFraudDetection": true,
              "includeComplianceCheck": true,
              "customerData": {
                "creditScore": 750,
                "annualIncome": 102000.00,
                "debtToIncomeRatio": 0.35,
                "employmentHistory": 24,
                "homeOwnership": "RENT"
              },
              "loanData": {
                "requestedAmount": 50000.00,
                "loanPurpose": "HOME_IMPROVEMENT",
                "loanTerm": 60,
                "interestRate": 5.25
              }
            }
            """.formatted(loanAppId);

        String endpoint = "/api/v1/ai/analyze/loan-application";
        String htu = baseUrl() + endpoint;

        try (HttpClient client = HttpClient.newHttpClient()) {
            // 1. Missing Authorization -> 401
            HttpResponse<String> noAuth = client.send(
                HttpRequest.newBuilder(URI.create(htu))
                    .header("Content-Type", "application/json")
                    .header("DPoP", buildDpopProof("POST", htu, officerToken, OFFICER_DPOP_KEY))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header("X-Idempotency-Key", "idem-no-auth")
                    .POST(HttpRequest.BodyPublishers.ofString(validBody))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(401, noAuth.statusCode());

            // 2. Missing DPoP -> 401
            HttpResponse<String> noDpop = client.send(
                HttpRequest.newBuilder(URI.create(htu))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + officerToken)
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header("X-Idempotency-Key", "idem-no-dpop")
                    .POST(HttpRequest.BodyPublishers.ofString(validBody))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(401, noDpop.statusCode());
            assertTrue(noDpop.headers().firstValue("Content-Type").orElse("").contains("application/problem+json"));

            // 3. Wrong DPoP binding key -> 401
            HttpResponse<String> wrongKey = client.send(
                HttpRequest.newBuilder(URI.create(htu))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + officerToken)
                    .header("DPoP", buildDpopProof("POST", htu, officerToken, OTHER_OFFICER_DPOP_KEY))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header("X-Idempotency-Key", "idem-wrong-key")
                    .POST(HttpRequest.BodyPublishers.ofString(validBody))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(401, wrongKey.statusCode());

            // 4. Invalid X-FAPI-Interaction-ID -> 400
            HttpResponse<String> badFapiId = client.send(
                HttpRequest.newBuilder(URI.create(htu))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + officerToken)
                    .header("DPoP", buildDpopProof("POST", htu, officerToken, OFFICER_DPOP_KEY))
                    .header("X-FAPI-Interaction-ID", "not-a-uuid")
                    .header("X-Idempotency-Key", "idem-bad-fapi")
                    .POST(HttpRequest.BodyPublishers.ofString(validBody))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(400, badFapiId.statusCode());
            assertTrue(badFapiId.body().contains("invalid_fapi_interaction_id"));

            // 5. Missing X-Idempotency-Key -> 400
            HttpResponse<String> missingIdem = client.send(
                HttpRequest.newBuilder(URI.create(htu))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + officerToken)
                    .header("DPoP", buildDpopProof("POST", htu, officerToken, OFFICER_DPOP_KEY))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .POST(HttpRequest.BodyPublishers.ofString(validBody))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(400, missingIdem.statusCode());

            // 6. Unauthorized role (MSF_AGENT) -> 403
            HttpResponse<String> forbiddenRole = postAi(
                client, endpoint, "Bearer " + msfAgentToken, OFFICER_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-forbid-" + UUID.randomUUID(), traceparent, validBody
            );
            assertEquals(403, forbiddenRole.statusCode());

            // 7. Bean validation failure (creditScore 200 < 300) -> 400
            HttpResponse<String> invalidPayload = postAi(
                client, endpoint, "Bearer " + officerToken, OFFICER_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-val-" + UUID.randomUUID(), traceparent,
                validBody.replace("750", "200")
            );
            assertEquals(400, invalidPayload.statusCode());
            assertTrue(invalidPayload.body().contains("validation_failed"));

            // 8. Valid LOAN_OFFICER request -> 200 OK + FAPI headers + outbox audit events
            String fapiId = UUID.randomUUID().toString();
            String idemKey = "idem-ai-ok-" + UUID.randomUUID();
            HttpResponse<String> okResp = postAi(
                client, endpoint, "Bearer " + officerToken, OFFICER_DPOP_KEY,
                fapiId, idemKey, traceparent, validBody
            );
            assertEquals(200, okResp.statusCode(), okResp.body());
            assertEquals(fapiId, okResp.headers().firstValue("X-FAPI-Interaction-ID").orElse(""));
            assertEquals(idemKey, okResp.headers().firstValue("X-Idempotency-Key").orElse(""));
            JsonNode okJson = jsonMapper.readTree(okResp.body());
            String analysisId = okJson.path("analysisId").asText();
            assertEquals("APPROVE", okJson.path("overallRecommendation").asText());
            assertEquals("PASS", okJson.path("complianceCheck").path("shariaCompliance").asText());
            assertEquals(2, outboxPublisher.findByCaseId(loanAppId).size());

            // 9. Idempotent replay -> identical analysisId & no extra outbox event
            HttpResponse<String> replayResp = postAi(
                client, endpoint, "Bearer " + officerToken, OFFICER_DPOP_KEY,
                UUID.randomUUID().toString(), idemKey, traceparent, validBody
            );
            assertEquals(200, replayResp.statusCode());
            assertEquals(analysisId, jsonMapper.readTree(replayResp.body()).path("analysisId").asText());
            assertEquals(2, outboxPublisher.findByCaseId(loanAppId).size());

            // 10. Different payload with same X-Idempotency-Key -> 409 Conflict
            HttpResponse<String> conflictResp = postAi(
                client, endpoint, "Bearer " + officerToken, OFFICER_DPOP_KEY,
                UUID.randomUUID().toString(), idemKey, traceparent,
                validBody.replace("50000.00", "65000.00")
            );
            assertEquals(409, conflictResp.statusCode());

            // 11. RFC 9449 Authorization: DPoP <jwt> scheme works for UNDERWRITER
            HttpResponse<String> dpopSchemeResp = postAi(
                client, endpoint, "DPoP " + underwriterToken, UNDERWRITER_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-uw-" + UUID.randomUUID(), traceparent, validBody
            );
            assertEquals(200, dpopSchemeResp.statusCode(), dpopSchemeResp.body());

            // 12. GET /api/v1/ai/analyses/{analysisId}: owner 200, auditor 200, other officer 403, missing 404
            String getPath = "/api/v1/ai/analyses/" + analysisId;
            assertEquals(200, getAi(client, getPath, "Bearer " + officerToken, OFFICER_DPOP_KEY, traceparent).statusCode());
            assertEquals(200, getAi(client, getPath, "Bearer " + auditorToken, AUDITOR_DPOP_KEY, traceparent).statusCode());
            assertEquals(403, getAi(client, getPath, "Bearer " + otherOfficerToken, OTHER_OFFICER_DPOP_KEY, traceparent).statusCode());
            assertEquals(404, getAi(client, "/api/v1/ai/analyses/AI-MISSING", "Bearer " + officerToken, OFFICER_DPOP_KEY, traceparent).statusCode());

            // Verify outbox events contain non-zero traceparent and no empty fields
            outboxPublisher.findByCaseId(loanAppId).forEach(ev -> {
                assertFalse(ev.ceId().isBlank());
                assertEquals(traceparent, ev.traceparent());
            });
        }
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    private HttpResponse<String> postAi(
        HttpClient client,
        String path,
        String authHeader,
        KeyPair dpopKeyPair,
        String fapiId,
        String idempotencyKey,
        String traceparent,
        String body
    ) throws Exception {
        String accessToken = authHeader.substring(authHeader.indexOf(' ') + 1);
        String htu = baseUrl() + path;
        String dpop = buildDpopProof("POST", htu, accessToken, dpopKeyPair);
        HttpRequest req = HttpRequest.newBuilder(URI.create(htu))
            .timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/json")
            .header("Authorization", authHeader)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", fapiId)
            .header("X-Idempotency-Key", idempotencyKey)
            .header("X-FAPI-Customer-IP-Address", "192.168.1.100")
            .header("traceparent", traceparent)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> getAi(
        HttpClient client,
        String path,
        String authHeader,
        KeyPair dpopKeyPair,
        String traceparent
    ) throws Exception {
        String accessToken = authHeader.substring(authHeader.indexOf(' ') + 1);
        String htu = baseUrl() + path;
        String dpop = buildDpopProof("GET", htu, accessToken, dpopKeyPair);
        HttpRequest req = HttpRequest.newBuilder(URI.create(htu))
            .timeout(Duration.ofSeconds(5))
            .header("Authorization", authHeader)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
            .header("traceparent", traceparent)
            .GET()
            .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static String buildSignedJwt(String subject, List<String> roles, KeyPair dpopKeyPair) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            Instant now = Instant.now();
            Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", TEST_KID);
            String cnfJkt = computeEcJwkThumbprint((ECPublicKey) dpopKeyPair.getPublic());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("iss", ISSUER);
            payload.put("aud", AUDIENCE);
            payload.put("sub", subject);
            payload.put("roles", roles);
            payload.put("iat", now.getEpochSecond());
            payload.put("exp", now.plusSeconds(300).getEpochSecond());
            payload.put("cnf", Map.of("jkt", cnfJkt));

            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            String signingInput = enc.encodeToString(mapper.writeValueAsBytes(header))
                + "."
                + enc.encodeToString(mapper.writeValueAsBytes(payload));
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(ISSUER_KEY.getPrivate());
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + enc.encodeToString(signer.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign test JWT", ex);
        }
    }

    private static String buildDpopProof(String htm, String htu, String accessToken, KeyPair dpopKeyPair) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            ECPublicKey ecPub = (ECPublicKey) dpopKeyPair.getPublic();
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            Map<String, Object> jwk = Map.of(
                "kty", "EC",
                "crv", "P-256",
                "x", enc.encodeToString(toFixed32Bytes(ecPub.getW().getAffineX())),
                "y", enc.encodeToString(toFixed32Bytes(ecPub.getW().getAffineY()))
            );
            Map<String, Object> header = Map.of("typ", "dpop+jwt", "alg", "ES256", "jwk", jwk);
            Map<String, Object> payload = Map.of(
                "jti", UUID.randomUUID().toString(),
                "htm", htm,
                "htu", htu,
                "iat", Instant.now().getEpochSecond(),
                "ath", Fapi2JwsVerifier.computeSha256Base64Url(accessToken.getBytes(StandardCharsets.US_ASCII))
            );
            String signingInput = enc.encodeToString(mapper.writeValueAsBytes(header))
                + "."
                + enc.encodeToString(mapper.writeValueAsBytes(payload));
            Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
            signer.initSign(dpopKeyPair.getPrivate());
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + enc.encodeToString(signer.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign DPoP proof", ex);
        }
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey pub = (RSAPublicKey) ISSUER_KEY.getPublic();
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            Map<String, Object> jwk = Map.of(
                "kty", "RSA",
                "kid", TEST_KID,
                "alg", "RS256",
                "use", "sig",
                "n", enc.encodeToString(unsignedBytes(pub.getModulus())),
                "e", enc.encodeToString(unsignedBytes(pub.getPublicExponent()))
            );
            return new ObjectMapper().writeValueAsString(Map.of("keys", List.of(jwk)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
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
