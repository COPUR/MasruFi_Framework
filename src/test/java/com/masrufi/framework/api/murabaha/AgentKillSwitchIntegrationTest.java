package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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

@SpringBootTest(properties = "masrufi.kill-switch.enabled=true")
@AutoConfigureMockMvc
class AgentKillSwitchIntegrationTest {

    private static final String TEST_KID = "ks-test-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";
    private static final String BASE_HOST = "http://localhost";
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair ADMIN_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AGENT_ONE_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AGENT_TWO_DPOP_KEY = generateEcKeyPair();

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    @DynamicPropertySource
    static void configureFapi2(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", AgentKillSwitchIntegrationTest::issuerJwksJson);
    }

    @Test
    void enforcesFapi2DpopRbacPerAgentIsolationAndOpenApiSchemaConformance() throws Exception {
        String auditorToken = buildSignedJwt("sharia-auditor-01", List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);
        String adminToken = buildSignedJwt("platform-admin-01", List.of("ADMIN"), ADMIN_DPOP_KEY);
        String agent1Token = buildSignedJwt("agent-ks-01", List.of("MSF_AGENT"), AGENT_ONE_DPOP_KEY);
        String agent2Token = buildSignedJwt("agent-ks-02", List.of("MSF_AGENT"), AGENT_TWO_DPOP_KEY);

        String engagePath = "/api/v1/msf/agents/agent-ks-01/kill-switch/engage";
        String releasePath = "/api/v1/msf/agents/agent-ks-01/kill-switch/release";
        String statusPath = "/api/v1/msf/agents/agent-ks-01/kill-switch";

        // 1. Unauthenticated / missing DPoP -> 401 problem+json
        mockMvc.perform(post(engagePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "ks-unauth-" + UUID.randomUUID())
                .content("{\"reason\":\"No auth\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", "DPoP"))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post(engagePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + auditorToken)
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "ks-nodpop-" + UUID.randomUUID())
                .content("{\"reason\":\"No DPoP\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 2. ROLE_MSF_AGENT receives 403 on engage, release, and status
        for (String mutPath : List.of(engagePath, releasePath)) {
            mockMvc.perform(post(mutPath)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + agent1Token)
                    .header("DPoP", buildDpopProof("POST", BASE_HOST + mutPath, agent1Token, AGENT_ONE_DPOP_KEY))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header("Idempotency-Key", "ks-agent-forbid-" + UUID.randomUUID())
                    .content("{\"reason\":\"Self toggle attempt\"}"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("forbidden"));
        }
        mockMvc.perform(get(statusPath)
                .header("Authorization", "Bearer " + agent1Token)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + statusPath, agent1Token, AGENT_ONE_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 3. Create mandates for agent-ks-01 and agent-ks-02
        String mandate1Id = createMandate("agent-ks-01", "cust-ks-01", agent1Token, AGENT_ONE_DPOP_KEY);
        String mandate2Id = createMandate("agent-ks-02", "cust-ks-02", agent2Token, AGENT_TWO_DPOP_KEY);

        // 4. ROLE_SHARIA_AUDITOR engages kill switch for agent-ks-01
        String engageIdem = "ks-eng-" + UUID.randomUUID();
        String engageFapiId = UUID.randomUUID().toString();
        MvcResult engageResult = mockMvc.perform(post(engagePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + auditorToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + engagePath, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", engageFapiId)
                .header("Idempotency-Key", engageIdem)
                .header("traceparent", TRACEPARENT)
                .content("{\"reason\":\"Suspicious burst detected\"}"))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", engageFapiId))
            .andExpect(jsonPath("$.agentId").value("agent-ks-01"))
            .andExpect(jsonPath("$.engaged").value(true))
            .andExpect(jsonPath("$.updatedBy").value("sharia-auditor-01"))
            .andReturn();

        // Validate live response against OpenAPI Draft 2020-12 AgentKillSwitchResponse schema
        validateAgainstOpenApiResponseSchema(engageResult.getResponse().getContentAsString());

        // 5. Idempotency conflict returns 409
        mockMvc.perform(post(engagePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + auditorToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + engagePath, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", engageIdem)
                .content("{\"reason\":\"Different conflicting reason\"}"))
            .andExpect(status().isConflict())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("idempotency_conflict"));

        // 6. agent-ks-01 is blocked with 403 application/problem+json & zero requested events
        String reqPath = "/api/v1/msf/murabaha/requests";
        mockMvc.perform(post(reqPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + agent1Token)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + reqPath, agent1Token, AGENT_ONE_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "req-blocked-" + UUID.randomUUID())
                .header("traceparent", TRACEPARENT)
                .content(murabahaRequestJson(mandate1Id, "cust-ks-01")))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("agent_kill_switch_engaged"))
            .andExpect(jsonPath("$.status").value(403));

        MvcResult outboxResult = mockMvc.perform(get("/api/v1/msf/murabaha/outbox")
                .header("Authorization", "Bearer " + agent1Token)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + "/api/v1/msf/murabaha/outbox", agent1Token, AGENT_ONE_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode events = jsonMapper.readTree(outboxResult.getResponse().getContentAsString()).path("events");
        for (JsonNode ev : events) {
            if (mandate1Id.equals(ev.path("mandateId").asText())) {
                assertFalse(
                    "evt.msf.murabaha.requested.v1".equals(ev.path("ceType").asText()),
                    "No evt.msf.murabaha.requested.v1 may be emitted for killed agent"
                );
            }
        }

        // 7. Per-agent isolation: agent-ks-02 is unaffected and creates Murabaha case (201)
        mockMvc.perform(post(reqPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + agent2Token)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + reqPath, agent2Token, AGENT_TWO_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "req-agent2-" + UUID.randomUUID())
                .header("traceparent", TRACEPARENT)
                .content(murabahaRequestJson(mandate2Id, "cust-ks-02")))
            .andExpect(status().isCreated());

        // 8. ROLE_ADMIN inspects status and releases kill switch (acting party derived from principal)
        mockMvc.perform(get(statusPath)
                .header("Authorization", "Bearer " + adminToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + statusPath, adminToken, ADMIN_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.engaged").value(true))
            .andExpect(jsonPath("$.updatedBy").value("sharia-auditor-01"));

        MvcResult releaseResult = mockMvc.perform(post(releasePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + adminToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + releasePath, adminToken, ADMIN_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "ks-rel-" + UUID.randomUUID())
                .header("traceparent", TRACEPARENT)
                .content("{\"reason\":\"Incident resolved by platform admin\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.engaged").value(false))
            .andExpect(jsonPath("$.updatedBy").value("platform-admin-01"))
            .andReturn();
        validateAgainstOpenApiResponseSchema(releaseResult.getResponse().getContentAsString());

        // 9. agent-ks-01 can now start Murabaha cases again (201 Created)
        mockMvc.perform(post(reqPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + agent1Token)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + reqPath, agent1Token, AGENT_ONE_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "req-after-release-" + UUID.randomUUID())
                .header("traceparent", TRACEPARENT)
                .content(murabahaRequestJson(mandate1Id, "cust-ks-01")))
            .andExpect(status().isCreated());

        // 10. Blank reason rejected with 400 validation_failed
        mockMvc.perform(post(engagePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + adminToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + engagePath, adminToken, ADMIN_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "ks-bad-" + UUID.randomUUID())
                .content("{\"reason\":\"   \"}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("validation_failed"));
    }

    private void validateAgainstOpenApiResponseSchema(String responseJson) throws Exception {
        JsonNode openApi = yamlMapper.readTree(Files.readString(Path.of("docs/contracts/openapi/msf-murabaha-v1.yaml")));
        JsonNode schemas = openApi.path("components").path("schemas");
        // Resolve local $ref for Draft 2020-12 standalone validation
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        root.put("$ref", "#/components/schemas/AgentKillSwitchResponse");
        root.put("components", Map.of("schemas", jsonMapper.convertValue(schemas, Map.class)));
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        Schema schema = registry.getSchema(jsonMapper.valueToTree(root));
        List<Error> errors = schema.validate(responseJson, InputFormat.JSON);
        assertTrue(errors.isEmpty(), "AgentKillSwitchResponse schema violation: " + errors);
    }

    private String createMandate(String agentId, String customerId, String token, KeyPair key) throws Exception {
        String path = "/api/v1/msf/mandates";
        String body = """
            {
              "agentId": "%s",
              "customerId": "%s",
              "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
              "maxFinancingMinor": 50000000,
              "dailyAggregateCapMinor": 100000000,
              "currency": "AED",
              "allowedAssetCategories": ["VEHICLE", "EQUIPMENT"],
              "expiresAt": "2028-12-31T23:59:59Z"
            }
            """.formatted(agentId, customerId);
        MvcResult result = mockMvc.perform(post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + path, token, key))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "mnd-" + UUID.randomUUID())
                .content(body))
            .andExpect(status().isCreated())
            .andReturn();
        String mandateId = jsonMapper.readTree(result.getResponse().getContentAsString()).path("mandateId").asText();
        assertEquals(true, !mandateId.isBlank());
        return mandateId;
    }

    private static String murabahaRequestJson(String mandateId, String customerId) {
        return """
            {
              "mandateId": "%s",
              "customerId": "%s",
              "assetCategory": "VEHICLE",
              "assetDescription": "Electric Utility Van",
              "supplierRef": "sup-ae-101",
              "costPriceMinor": 10000000,
              "proposedMarkupMinor": 800000,
              "currency": "AED",
              "installmentCount": 24,
              "shariaRuleVersion": "SB-MUR-2026.1"
            }
            """.formatted(mandateId, customerId);
    }

    private static String buildSignedJwt(String subject, List<String> roles, KeyPair dpopKey) throws Exception {
        Instant now = Instant.now();
        Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", TEST_KID);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", ISSUER);
        payload.put("aud", AUDIENCE);
        payload.put("sub", subject);
        payload.put("roles", roles);
        payload.put("iat", now.getEpochSecond());
        payload.put("exp", now.plusSeconds(300).getEpochSecond());
        payload.put("cnf", Map.of("jkt", computeEcJwkThumbprint((ECPublicKey) dpopKey.getPublic())));

        ObjectMapper mapper = new ObjectMapper();
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String signingInput = enc.encodeToString(mapper.writeValueAsBytes(header))
            + "." + enc.encodeToString(mapper.writeValueAsBytes(payload));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(ISSUER_KEY.getPrivate());
        signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + enc.encodeToString(signer.sign());
    }

    private static String buildDpopProof(String htm, String htu, String accessToken, KeyPair dpopKey) throws Exception {
        ECPublicKey ecPub = (ECPublicKey) dpopKey.getPublic();
        Map<String, Object> header = Map.of("typ", "dpop+jwt", "alg", "ES256", "jwk", ecPublicJwkMap(ecPub));
        Map<String, Object> payload = Map.of(
            "jti", UUID.randomUUID().toString(),
            "htm", htm,
            "htu", htu,
            "iat", Instant.now().getEpochSecond(),
            "ath", Fapi2JwsVerifier.computeSha256Base64Url(accessToken.getBytes(StandardCharsets.US_ASCII))
        );
        ObjectMapper mapper = new ObjectMapper();
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String signingInput = enc.encodeToString(mapper.writeValueAsBytes(header))
            + "." + enc.encodeToString(mapper.writeValueAsBytes(payload));
        Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
        signer.initSign(dpopKey.getPrivate());
        signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + enc.encodeToString(signer.sign());
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey pub = (RSAPublicKey) ISSUER_KEY.getPublic();
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            Map<String, Object> jwk = Map.of(
                "kty", "RSA", "kid", TEST_KID, "alg", "RS256", "use", "sig",
                "n", enc.encodeToString(unsignedBytes(pub.getModulus())),
                "e", enc.encodeToString(unsignedBytes(pub.getPublicExponent()))
            );
            return new ObjectMapper().writeValueAsString(Map.of("keys", List.of(jwk)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Map<String, Object> ecPublicJwkMap(ECPublicKey pub) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        return Map.of(
            "kty", "EC", "crv", "P-256",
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
        return (raw.length > 1 && raw[0] == 0) ? Arrays.copyOfRange(raw, 1, raw.length) : raw;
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
