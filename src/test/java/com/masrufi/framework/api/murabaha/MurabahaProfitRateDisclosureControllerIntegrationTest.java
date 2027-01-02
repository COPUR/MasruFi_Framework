package com.masrufi.framework.api.murabaha;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.murabaha.AgentKillSwitchService;
import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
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
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * FAPI2 + DPoP HTTP controller and OpenAPI 3.1.0 contract integration tests for
 * {@code POST /api/v1/msf/murabaha/requests/{caseId}/profit-rate-disclosure} (MSF-79).
 */
@SpringBootTest(properties = "masrufi.kill-switch.enabled=true")
@AutoConfigureMockMvc
class MurabahaProfitRateDisclosureControllerIntegrationTest {

    private static final String TEST_KID = "disc-ctrl-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";
    private static final String BASE_HOST = "http://localhost";
    private static final Instant MANDATE_EXPIRY = Instant.parse("2028-12-31T00:00:00Z");

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair RESTRICTED_AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair CUSTOMER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();

    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AgentMandateRepositoryPort mandateRepository;

    @Autowired
    private MurabahaCaseRepositoryPort caseRepository;

    @Autowired
    private ShariaBoardRuleCatalog ruleCatalog;

    @Autowired
    private AuditService auditService;

    @Autowired
    private AgentKillSwitchService killSwitchService;

    @DynamicPropertySource
    static void configureFapi2Properties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add(
            "masrufi.security.fapi2.public-keys-json",
            MurabahaProfitRateDisclosureControllerIntegrationTest::issuerJwksJson
        );
    }

    @Test
    void enforcesFapi2RbacMandateScopeIdempotencyReplayAndProblemDetailsOverHttp() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String agentId = "agent-disc-" + suffix;
        String restrictedAgentId = "agent-noscope-" + suffix;
        String customerId = "cust-disc-" + suffix;
        String auditorId = "auditor-disc-" + suffix;
        String mandateId = "mnd-disc-" + suffix;
        String restrictedMandateId = "mnd-noscope-" + suffix;
        String caseIdA = "case-disc-a-" + suffix;
        String caseIdB = "case-disc-b-" + suffix;
        String restrictedCaseId = "case-noscope-" + suffix;
        String noOwnCaseId = "case-noown-" + suffix;
        String overCapCaseId = "case-overcap-" + suffix;
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        mandateRepository.save(new AgentMandate(
            mandateId,
            agentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
        mandateRepository.save(new AgentMandate(
            restrictedMandateId,
            restrictedAgentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));

        caseRepository.save(preparedCase(caseIdA, mandateId, customerId));
        caseRepository.save(preparedCase(caseIdB, mandateId, customerId));
        caseRepository.save(preparedCase(restrictedCaseId, restrictedMandateId, customerId));
        caseRepository.save(MurabahaFinancingCase.rehydrate(
            noOwnCaseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Sedan",
            "SUP-79",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1",
            MurabahaCaseStatus.SHARIA_APPROVED,
            List.of("Approved"),
            null,
            null,
            null,
            null,
            false,
            List.of(),
            0L
        ));
        MurabahaFinancingCase overCap = preparedCase(overCapCaseId, mandateId, customerId);
        overCap.amendMarkup(5_000_000L, Instant.parse("2026-01-01T09:30:00Z"));
        caseRepository.save(overCap);

        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String restrictedAgentToken = buildSignedJwt(restrictedAgentId, List.of("MSF_AGENT"), RESTRICTED_AGENT_DPOP_KEY);
        String customerToken = buildSignedJwt(customerId, List.of("MSF_CUSTOMER"), CUSTOMER_DPOP_KEY);
        String auditorToken = buildSignedJwt(auditorId, List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);

        String pathA = "/api/v1/msf/murabaha/requests/" + caseIdA + "/profit-rate-disclosure";
        String pathB = "/api/v1/msf/murabaha/requests/" + caseIdB + "/profit-rate-disclosure";
        String pathRestricted = "/api/v1/msf/murabaha/requests/" + restrictedCaseId + "/profit-rate-disclosure";
        String pathNoOwn = "/api/v1/msf/murabaha/requests/" + noOwnCaseId + "/profit-rate-disclosure";
        String pathOverCap = "/api/v1/msf/murabaha/requests/" + overCapCaseId + "/profit-rate-disclosure";

        // 1. Missing Authorization -> 401 Unauthorized
        String fapi401 = UUID.randomUUID().toString();
        mockMvc.perform(post(pathA)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathA, customerToken, CUSTOMER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapi401)
                .header("Idempotency-Key", "idem-unauth-" + suffix))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", "DPoP"))
            .andExpect(header().string("X-FAPI-Interaction-ID", fapi401))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 2. Unauthorized role (SHARIA_AUDITOR) -> 403 Forbidden
        mockMvc.perform(post(pathA)
                .header("Authorization", "DPoP " + auditorToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathA, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-auditor-" + suffix))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 3. Missing Idempotency-Key -> 400 Bad Request; Overlong Idempotency-Key (> 128 chars) -> 400 Bad Request
        mockMvc.perform(post(pathA)
                .header("Authorization", "DPoP " + customerToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathA, customerToken, CUSTOMER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(content().string(containsString("missing_idempotency_key")));

        mockMvc.perform(post(pathA)
                .header("Authorization", "DPoP " + customerToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathA, customerToken, CUSTOMER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "k".repeat(129)))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(content().string(containsString("invalid_idempotency_key")));

        // 4. Authorized MSF_CUSTOMER -> 200 OK with strict OpenAPI 3.1.0 response schema validation
        String sharedKey = "idem-http-79-" + suffix;
        String fapiOk = UUID.randomUUID().toString();
        MvcResult firstRes = mockMvc.perform(post(pathA)
                .header("Authorization", "DPoP " + customerToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathA, customerToken, CUSTOMER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiOk)
                .header("Idempotency-Key", sharedKey)
                .header("traceparent", traceparent))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiOk))
            .andExpect(header().string("traceparent", traceparent))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andReturn();

        String firstBody = firstRes.getResponse().getContentAsString();
        JsonNode firstJson = jsonMapper.readTree(firstBody);
        assertEquals(caseIdA, firstJson.path("caseId").asText());
        assertEquals(10_000_000L, firstJson.path("costPriceMinor").asLong());
        assertEquals(800_000L, firstJson.path("markupMinor").asLong());
        assertEquals(10_800_000L, firstJson.path("totalSaleMinor").asLong());
        assertEquals(800L, firstJson.path("profitRateBps").asLong());
        assertEquals("AED", firstJson.path("currency").asText());
        assertEquals("SB-MUR-2026.1", firstJson.path("shariaRuleVersion").asText());
        assertTrue(firstJson.path("assetOwnershipVerified").asBoolean());
        assertTrue(firstJson.path("immutableBeforeAcceptance").asBoolean());
        assertFalse(firstJson.path("disclosureId").asText().isBlank());
        assertEquals(64, firstJson.path("disclosureDigest").asText().length());
        assertValidAgainstOpenApiResponseSchema(firstBody);

        // 5. Whitespace-padded Idempotency-Key replays identically -> 200 OK same disclosureId & digest
        MvcResult replayRes = mockMvc.perform(post(pathA)
                .header("Authorization", "DPoP " + customerToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathA, customerToken, CUSTOMER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "  " + sharedKey + "  ")
                .header("traceparent", traceparent))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode replayJson = jsonMapper.readTree(replayRes.getResponse().getContentAsString());
        assertEquals(firstJson.path("disclosureId").asText(), replayJson.path("disclosureId").asText());
        assertEquals(firstJson.path("disclosureDigest").asText(), replayJson.path("disclosureDigest").asText());
        assertEquals(firstJson.path("disclosedAt").asText(), replayJson.path("disclosedAt").asText());

        // 6. Reusing same Idempotency-Key for a different case -> 409 idempotency_conflict
        mockMvc.perform(post(pathB)
                .header("Authorization", "DPoP " + customerToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathB, customerToken, CUSTOMER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", sharedKey))
            .andExpect(status().isConflict())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(content().string(containsString("idempotency_conflict")));

        // 7. Delegated MSF_AGENT lacking msf:murabaha:contract scope -> 403 mandate_violation + durable DENIED audit
        mockMvc.perform(post(pathRestricted)
                .header("Authorization", "DPoP " + restrictedAgentToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathRestricted, restrictedAgentToken, RESTRICTED_AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-noscope-" + suffix))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(content().string(containsString("mandate_violation")));
        assertTrue(auditService.findAuditTrailForEntity(restrictedCaseId).stream().anyMatch(r ->
            "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                && AuditService.OUTCOME_DENIED.equals(r.outcome())
                && restrictedAgentId.equals(r.actorId())
                && r.metadataJson().contains("mandate_policy_violation")
        ));

        // 8. Delegated MSF_AGENT with msf:murabaha:contract scope -> 200 OK reaffirming identical disclosureId
        MvcResult agentReaffirmRes = mockMvc.perform(post(pathA)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathA, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-agent-reaffirm-" + suffix))
            .andExpect(status().isOk())
            .andReturn();
        assertEquals(
            firstJson.path("disclosureId").asText(),
            jsonMapper.readTree(agentReaffirmRes.getResponse().getContentAsString()).path("disclosureId").asText()
        );

        // 9. Missing asset ownership -> 409 asset_ownership_required
        mockMvc.perform(post(pathNoOwn)
                .header("Authorization", "DPoP " + customerToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathNoOwn, customerToken, CUSTOMER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-noown-" + suffix))
            .andExpect(status().isConflict())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(content().string(containsString("asset_ownership_required")));

        // 10. Over-cap markup -> 422 sharia_compliance_rejected
        mockMvc.perform(post(pathOverCap)
                .header("Authorization", "DPoP " + customerToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + pathOverCap, customerToken, CUSTOMER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-overcap-" + suffix))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(content().string(containsString("sharia_compliance_rejected")));

        // 11. Engaged kill switch -> 403 agent_kill_switch_engaged + durable DENIED audit
        killSwitchService.engage(
            "idem-ks-http-eng-" + suffix,
            UUID.randomUUID().toString(),
            null,
            auditorId,
            agentId,
            "MSF-79 HTTP kill-switch test"
        );
        try {
            mockMvc.perform(post(pathB)
                    .header("Authorization", "DPoP " + agentToken)
                    .header("DPoP", buildDpopProof("POST", BASE_HOST + pathB, agentToken, AGENT_DPOP_KEY))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header("Idempotency-Key", "idem-ks-http-" + suffix))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().string(containsString("agent_kill_switch_engaged")));
            assertTrue(auditService.findAuditTrailForEntity(caseIdB).stream().anyMatch(r ->
                "DISCLOSE_PROFIT_RATE".equals(r.eventType())
                    && AuditService.OUTCOME_DENIED.equals(r.outcome())
                    && agentId.equals(r.actorId())
                    && r.metadataJson().contains("agent_kill_switch_engaged")
            ));
        } finally {
            killSwitchService.release(
                "idem-ks-http-rel-" + suffix,
                UUID.randomUUID().toString(),
                null,
                auditorId,
                agentId,
                "MSF-79 HTTP test cleanup"
            );
        }
    }

    @Test
    void openApi31SpecsExposeProfitRateDisclosureEndpointAndStrictSchema() throws Exception {
        for (Path specPath : List.of(
            Path.of("docs/contracts/openapi/msf-murabaha-v1.yaml"),
            Path.of("docs/api/openapi.yml")
        )) {
            String raw = Files.readString(specPath);
            assertFalse(raw.contains("nullable: true"), specPath + " must not contain nullable: true");
            JsonNode doc = yamlMapper.readTree(raw);
            assertEquals("3.1.0", doc.path("openapi").asText());

            JsonNode postOp = doc.path("paths")
                .path("/api/v1/msf/murabaha/requests/{caseId}/profit-rate-disclosure")
                .path("post");
            assertFalse(postOp.isMissingNode(), specPath + " missing profit-rate-disclosure POST path");
            assertEquals("discloseMurabahaProfitRate", postOp.path("operationId").asText());
            for (String status : List.of("200", "400", "401", "403", "404", "409", "422")) {
                assertFalse(
                    postOp.path("responses").path(status).isMissingNode(),
                    specPath + " missing HTTP " + status + " response"
                );
            }

            JsonNode schema = doc.path("components").path("schemas").path("ProfitRateDisclosureResponse");
            assertFalse(schema.isMissingNode(), specPath + " missing ProfitRateDisclosureResponse schema");
            assertFalse(
                schema.path("additionalProperties").asBoolean(true),
                specPath + " ProfitRateDisclosureResponse must set additionalProperties: false"
            );
            assertTrue(schema.path("properties").path("assetOwnershipVerified").path("const").asBoolean(false));
            assertTrue(schema.path("properties").path("immutableBeforeAcceptance").path("const").asBoolean(false));
        }
    }

    private void assertValidAgainstOpenApiResponseSchema(String responseJson) throws Exception {
        JsonNode openApi = yamlMapper.readTree(
            Files.readString(Path.of("docs/contracts/openapi/msf-murabaha-v1.yaml"))
        );
        ObjectNode rootSchema = jsonMapper.createObjectNode();
        rootSchema.put("$ref", "#/components/schemas/ProfitRateDisclosureResponse");
        rootSchema.set("components", openApi.path("components"));

        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        Schema schema = registry.getSchema(rootSchema);
        List<Error> errors = schema.validate(responseJson, InputFormat.JSON);
        assertTrue(errors.isEmpty(), "ProfitRateDisclosureResponse violated OpenAPI 3.1.0 schema: " + errors);
    }

    private MurabahaFinancingCase preparedCase(String caseId, String mandateId, String customerId) {
        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Electric SUV",
            "SUP-79",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-01-01T08:00:00Z"));
        financingCase.recordFinancierAssetOwnership(true, "ACQ-79", "OWN-79", Instant.parse("2026-01-01T09:00:00Z"));
        financingCase.prepareContract("ACQ-79");
        return financingCase;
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

        String signingInput = b64u(mapper.writeValueAsBytes(header))
            + "." + b64u(mapper.writeValueAsBytes(claims));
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

        String signingInput = b64u(mapper.writeValueAsBytes(header))
            + "." + b64u(mapper.writeValueAsBytes(claims));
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
