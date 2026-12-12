package com.masrufi.framework.api.contracts;

import static org.hamcrest.Matchers.containsString;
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
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.time.LocalDate;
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
class IslamicContractCatalogIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    @DynamicPropertySource
    static void configureLocalIssuer(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.auth-mode", () -> "local-issuer");
        registry.add("masrufi.security.public-base-url", () -> "http://localhost:18200");
        registry.add("masrufi.security.fapi2.issuer", () -> "http://localhost:18200");
        registry.add("masrufi.security.fapi2.audience", () -> "https://api.masrufi.example");
        registry.add("masrufi.security.local-issuer.agent-username", () -> "agent-1");
        registry.add("masrufi.security.local-issuer.agent-password", () -> "test-agent-secret-pass");
        registry.add("masrufi.security.local-issuer.signer-username", () -> "human-signer-01");
        registry.add("masrufi.security.local-issuer.signer-password", () -> "test-signer-secret-pass");
    }

    @Test
    void enforcesFapi2DpopCatalogApiExecutesMurabahaLifecycleAndMatchesOpenApi31AndRoadmap() throws Exception {
        // 1. Fail closed when unauthenticated
        String unauthFapiId = UUID.randomUUID().toString();
        mockMvc.perform(get("/api/v1/msf/contracts")
                .header("X-FAPI-Interaction-ID", unauthFapiId))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("X-FAPI-Interaction-ID", unauthFapiId))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 2. Issue agent & signer DPoP-bound tokens
        KeyPair agentKey = generateEcKeyPair();
        String agentToken = issueDpopToken("agent-1", "test-agent-secret-pass", agentKey);
        KeyPair signerKey = generateEcKeyPair();
        String signerToken = issueDpopToken("human-signer-01", "test-signer-secret-pass", signerKey);

        // 3. List all 6 Islamic contracts with FAPI2 + DPoP
        String listFapiId = UUID.randomUUID().toString();
        mockMvc.perform(get("/api/v1/msf/contracts")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", "http://localhost/api/v1/msf/contracts", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", listFapiId))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", listFapiId))
            .andExpect(header().string("Cache-Control", containsString("no-store")))
            .andExpect(jsonPath("$.totalCount").value(6))
            .andExpect(jsonPath("$.contracts[0].contractType").value("MURABAHA"))
            .andExpect(jsonPath("$.contracts[0].lifecycleStage").value("PRODUCTION_E2E"))
            .andExpect(jsonPath("$.contracts[1].contractType").value("QARD_HASSAN"))
            .andExpect(jsonPath("$.contracts[2].contractType").value("IJARAH"))
            .andExpect(jsonPath("$.contracts[3].contractType").value("MUSHARAKAH"))
            .andExpect(jsonPath("$.contracts[4].contractType").value("ISTISNA"))
            .andExpect(jsonPath("$.contracts[5].contractType").value("SALAM"));

        // 4. Single contract lookup + 404 RFC 9457 handling
        String getFapiId = UUID.randomUUID().toString();
        mockMvc.perform(get("/api/v1/msf/contracts/MURABAHA")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", "http://localhost/api/v1/msf/contracts/MURABAHA", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", getFapiId))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", getFapiId))
            .andExpect(jsonPath("$.contractType").value("MURABAHA"))
            .andExpect(jsonPath("$.lifecycleStage").value("PRODUCTION_E2E"));

        String notFoundFapiId = UUID.randomUUID().toString();
        mockMvc.perform(get("/api/v1/msf/contracts/UNKNOWN")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", "http://localhost/api/v1/msf/contracts/UNKNOWN", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", notFoundFapiId))
            .andExpect(status().isNotFound())
            .andExpect(header().string("X-FAPI-Interaction-ID", notFoundFapiId))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 5. Full Murabaha lifecycle end-to-end (create -> screen -> contract -> HITL approve -> schedule -> settle close)
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String mandateBody = jsonMapper.writeValueAsString(Map.of(
            "agentId", "agent-1",
            "customerId", "cust-1",
            "scopes", List.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            "maxFinancingMinor", 20000000L,
            "dailyAggregateCapMinor", 20000000L,
            "currency", "AED",
            "allowedAssetCategories", List.of("VEHICLE"),
            "expiresAt", Instant.now().plusSeconds(86400).toString()
        ));
        MvcResult mandateRes = performDpopPost("/api/v1/msf/mandates", agentToken, agentKey, "msf14-mnd-" + tag, mandateBody, 201);
        String mandateId = jsonMapper.readTree(mandateRes.getResponse().getContentAsString()).path("mandateId").asText();

        String requestBody = jsonMapper.writeValueAsString(Map.of(
            "mandateId", mandateId,
            "customerId", "cust-1",
            "assetCategory", "VEHICLE",
            "assetDescription", "MSF-14 Murabaha Fleet Vehicle",
            "supplierRef", "sup-1",
            "costPriceMinor", 10000000L,
            "proposedMarkupMinor", 800000L,
            "currency", "AED",
            "installmentCount", 24,
            "shariaRuleVersion", "SB-MUR-2026.1"
        ));
        MvcResult reqRes = performDpopPost("/api/v1/msf/murabaha/requests", agentToken, agentKey, "msf14-req-" + tag, requestBody, 201);
        String caseId = jsonMapper.readTree(reqRes.getResponse().getContentAsString()).path("caseId").asText();

        performDpopPost(
            "/api/v1/msf/murabaha/requests/" + caseId + "/screen",
            agentToken,
            agentKey,
            "msf14-scr-" + tag,
            jsonMapper.writeValueAsString(Map.of(
                "mandateId", mandateId,
                "supplierOwnershipVerified", true,
                "fixedNonCompoundingPrice", true
            )),
            200
        );

        performDpopPost(
            "/api/v1/msf/murabaha/requests/" + caseId + "/contract",
            agentToken,
            agentKey,
            "msf14-ctr-" + tag,
            jsonMapper.writeValueAsString(Map.of(
                "mandateId", mandateId,
                "assetAcquisitionRef", "acq-msf14-" + tag
            )),
            200
        );

        performDpopPost(
            "/api/v1/msf/murabaha/requests/" + caseId + "/sign",
            signerToken,
            signerKey,
            "msf14-sign-" + tag,
            jsonMapper.writeValueAsString(Map.of(
                "humanSignerId", "human-signer-01",
                "signatureReference", "hitl-msf14-" + tag,
                "approved", true
            )),
            200
        );

        performDpopPost(
            "/api/v1/msf/murabaha/requests/" + caseId + "/schedule",
            agentToken,
            agentKey,
            "msf14-sch-" + tag,
            jsonMapper.writeValueAsString(Map.of(
                "mandateId", mandateId,
                "firstDueDate", LocalDate.now().plusDays(30).toString()
            )),
            200
        );

        MvcResult settleRes = performDpopPost(
            "/api/v1/msf/murabaha/requests/" + caseId + "/settle",
            signerToken,
            signerKey,
            "msf14-stl-" + tag,
            jsonMapper.writeValueAsString(Map.of("ruleVersion", "SB-MUR-2026.1")),
            200
        );
        JsonNode settleJson = jsonMapper.readTree(settleRes.getResponse().getContentAsString());
        assertEquals("SETTLED", settleJson.path("status").asText());
        assertEquals(0L, settleJson.path("outstandingBalanceMinor").asLong());

        // 6. Both OpenAPI 3.1 contracts register /api/v1/msf/contracts endpoints
        for (String contractPath : List.of(
            "docs/contracts/openapi/msf-murabaha-v1.yaml",
            "docs/api/openapi.yml"
        )) {
            String raw = Files.readString(Path.of(contractPath), StandardCharsets.UTF_8);
            assertFalse(raw.contains("nullable: true"), "OpenAPI 3.1 must not contain nullable: true in " + contractPath);
            JsonNode spec = yamlMapper.readTree(raw);
            assertEquals("3.1.0", spec.path("openapi").asText());
            assertTrue(spec.path("paths").has("/api/v1/msf/contracts"), contractPath + " missing /api/v1/msf/contracts");
            assertTrue(
                spec.path("paths").has("/api/v1/msf/contracts/{contractType}"),
                contractPath + " missing /api/v1/msf/contracts/{contractType}"
            );
        }

        // 7. Target service migration & 5-model sequencing roadmap exists and covers all 6 contracts
        Path roadmapPath = Path.of("docs/architecture/islamic-contracts-service-roadmap.md");
        assertTrue(Files.exists(roadmapPath), "Expected roadmap doc at " + roadmapPath);
        String roadmap = Files.readString(roadmapPath, StandardCharsets.UTF_8);
        for (String term : List.of("Murabaha", "Qard Hassan", "Ijarah", "Musharakah", "Istisna", "Salam", "Strangler")) {
            assertTrue(roadmap.contains(term), "Roadmap doc must cover: " + term);
        }
    }

    private String issueDpopToken(String username, String password, KeyPair dpopKey) throws Exception {
        String req = jsonMapper.writeValueAsString(Map.of(
            "username", username,
            "password", password,
            "dpopJwk", ecJwk((ECPublicKey) dpopKey.getPublic())
        ));
        MvcResult tokenRes = mockMvc.perform(post("/oauth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(req))
            .andExpect(status().isOk())
            .andReturn();
        return jsonMapper.readTree(tokenRes.getResponse().getContentAsString()).path("access_token").asText();
    }

    private MvcResult performDpopPost(
        String path,
        String token,
        KeyPair dpopKey,
        String idemKey,
        String body,
        int expectedStatus
    ) throws Exception {
        String fapiId = UUID.randomUUID().toString();
        return mockMvc.perform(post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + token)
                .header("DPoP", buildDpopProof("POST", "http://localhost" + path, token, dpopKey))
                .header("X-FAPI-Interaction-ID", fapiId)
                .header("Idempotency-Key", idemKey)
                .content(body))
            .andExpect(status().is(expectedStatus))
            .andReturn();
    }

    private static KeyPair generateEcKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair();
    }

    private static Map<String, Object> ecJwk(ECPublicKey key) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("x", toBase64UrlFixed(key.getW().getAffineX(), 32));
        jwk.put("y", toBase64UrlFixed(key.getW().getAffineY(), 32));
        return jwk;
    }

    private static String buildDpopProof(String htm, String htu, String token, KeyPair dpopKey) throws Exception {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("typ", "dpop+jwt");
        header.put("alg", "ES256");
        header.put("jwk", ecJwk((ECPublicKey) dpopKey.getPublic()));
        byte[] ath = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("htm", htm);
        claims.put("htu", htu);
        claims.put("iat", Instant.now().getEpochSecond());
        claims.put("ath", Base64.getUrlEncoder().withoutPadding().encodeToString(ath));

        ObjectMapper om = new ObjectMapper();
        String h = Base64.getUrlEncoder().withoutPadding().encodeToString(om.writeValueAsString(header).getBytes(StandardCharsets.UTF_8));
        String p = Base64.getUrlEncoder().withoutPadding().encodeToString(om.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8));
        String input = h + "." + p;
        Signature sig = Signature.getInstance("SHA256withECDSAinP1363Format");
        sig.initSign(dpopKey.getPrivate());
        sig.update(input.getBytes(StandardCharsets.UTF_8));
        return input + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sig.sign());
    }

    private static String toBase64UrlFixed(BigInteger val, int size) {
        byte[] raw = val.toByteArray();
        byte[] out = new byte[size];
        int start = 0;
        while (start < raw.length && raw[start] == 0) {
            start++;
        }
        int copyLen = Math.min(size, raw.length - start);
        System.arraycopy(raw, raw.length - copyLen, out, size - copyLen, copyLen);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
    }
}
