package com.masrufi.framework.api.orchestration;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.audit.SecurityAuditLogRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationRepositoryPort;
import com.masrufi.framework.application.orchestration.ShariaProductOrchestrationService;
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
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

@SpringBootTest
@AutoConfigureMockMvc
class ShariaProductOrchestrationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ShariaProductOrchestrationRepositoryPort orchestrationRepository;

    @Autowired
    private SecurityAuditLogRepositoryPort auditLogRepository;

    @Autowired
    private OutboxPublishPort outboxPublisher;

    private final ObjectMapper jsonMapper = new ObjectMapper().findAndRegisterModules();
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
    void endToEndShariaProductOrchestrationEnforcesFapi2ComplianceIdempotencyAndContracts() throws Exception {
        // 1. Fail closed when unauthenticated
        String unauthFapiId = UUID.randomUUID().toString();
        mockMvc.perform(get("/api/v1/msf/orchestrations/orch-unauth")
                .header("X-FAPI-Interaction-ID", unauthFapiId))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("X-FAPI-Interaction-ID", unauthFapiId))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        KeyPair agentKey = generateEcKeyPair();
        String agentToken = issueDpopToken("agent-1", "test-agent-secret-pass", agentKey);
        KeyPair signerKey = generateEcKeyPair();
        String signerToken = issueDpopToken("human-signer-01", "test-signer-secret-pass", signerKey);

        // 2. Provision active MSF mandate
        String customerId = "cust-msf41-" + UUID.randomUUID().toString().substring(0, 8);
        String mandateId = createMandate(agentToken, agentKey, customerId);
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        // 3. Initiate & screen IJARAH orchestration + idempotent replay + 409 conflict
        String initiateBody = jsonMapper.writeValueAsString(Map.ofEntries(
            Map.entry("contractType", "IJARAH"),
            Map.entry("customerId", customerId),
            Map.entry("mandateId", mandateId),
            Map.entry("assetCategory", "EQUIPMENT"),
            Map.entry("assetDescription", "Clean Energy Solar Turbine"),
            Map.entry("principalMinor", 250_000L),
            Map.entry("profitOrRentalMinor", 15_000L),
            Map.entry("currency", "AED"),
            Map.entry("shariaRuleVersion", "SB-MUR-2026.1"),
            Map.entry("supplierOwnershipVerified", true),
            Map.entry("fixedNonCompoundingPrice", true)
        ));
        String initIdem = "idem-msf41-init-" + UUID.randomUUID();
        String initFapi = UUID.randomUUID().toString();
        MvcResult initRes = mockMvc.perform(post("/api/v1/msf/orchestrations")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", initFapi)
                .header("Idempotency-Key", initIdem)
                .header("traceparent", traceparent)
                .contentType(MediaType.APPLICATION_JSON)
                .content(initiateBody))
            .andExpect(status().isCreated())
            .andExpect(header().string("X-FAPI-Interaction-ID", initFapi))
            .andExpect(header().string("traceparent", traceparent))
            .andExpect(jsonPath("$.contractType").value("IJARAH"))
            .andExpect(jsonPath("$.shariaStandard").value("AAOIFI FAS-8 / FAS-32"))
            .andExpect(jsonPath("$.status").value("SCREENED_COMPLIANT"))
            .andExpect(jsonPath("$.totalObligationMinor").value(265_000L))
            .andReturn();

        String orchestrationId = jsonMapper.readTree(initRes.getResponse().getContentAsString())
            .path("orchestrationId").asText();
        assertFalse(orchestrationId.isBlank());

        // Idempotent replay returns exact same orchestrationId without duplicate records
        MvcResult replayRes = mockMvc.perform(post("/api/v1/msf/orchestrations")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", initIdem)
                .header("traceparent", traceparent)
                .contentType(MediaType.APPLICATION_JSON)
                .content(initiateBody))
            .andExpect(status().isCreated())
            .andReturn();
        assertEquals(
            orchestrationId,
            jsonMapper.readTree(replayRes.getResponse().getContentAsString()).path("orchestrationId").asText()
        );
        assertEquals(1, orchestrationRepository.findByCustomerId(customerId).size());

        // Same Idempotency-Key with mutated payload returns 409 Conflict
        String conflictBody = initiateBody.replace("250000", "260000");
        mockMvc.perform(post("/api/v1/msf/orchestrations")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", initIdem)
                .contentType(MediaType.APPLICATION_JSON)
                .content(conflictBody))
            .andExpect(status().isConflict())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("idempotency_conflict"));

        // 4. Retrieve by id & list by customer
        mockMvc.perform(get("/api/v1/msf/orchestrations/" + orchestrationId)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", "http://localhost/api/v1/msf/orchestrations/" + orchestrationId, agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.orchestrationId").value(orchestrationId));

        mockMvc.perform(get("/api/v1/msf/orchestrations")
                .param("customerId", customerId)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", "http://localhost/api/v1/msf/orchestrations", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalCount").value(1));

        // 5. Illegal state transition: settle before book returns 409
        mockMvc.perform(post("/api/v1/msf/orchestrations/" + orchestrationId + "/settle")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations/" + orchestrationId + "/settle", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-settle-premature-" + UUID.randomUUID()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("orchestration_state_conflict"));

        // 6. Book -> Settle -> Reverse (agent forbidden 403; human signer allowed 200)
        mockMvc.perform(post("/api/v1/msf/orchestrations/" + orchestrationId + "/book")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations/" + orchestrationId + "/book", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-book-" + UUID.randomUUID())
                .header("traceparent", traceparent))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("BOOKED"));

        mockMvc.perform(post("/api/v1/msf/orchestrations/" + orchestrationId + "/settle")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations/" + orchestrationId + "/settle", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-settle-" + UUID.randomUUID())
                .header("traceparent", traceparent))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SETTLED"));

        String reverseBody = jsonMapper.writeValueAsString(Map.of("reason", "Regulatory cooling-off reversal"));
        mockMvc.perform(post("/api/v1/msf/orchestrations/" + orchestrationId + "/reverse")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations/" + orchestrationId + "/reverse", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-rev-agent-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(reverseBody))
            .andExpect(status().isForbidden());

        String revIdem = "idem-rev-human-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/msf/orchestrations/" + orchestrationId + "/reverse")
                .header("Authorization", "DPoP " + signerToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations/" + orchestrationId + "/reverse", signerToken, signerKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", revIdem)
                .header("traceparent", traceparent)
                .contentType(MediaType.APPLICATION_JSON)
                .content(reverseBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REVERSED"))
            .andExpect(jsonPath("$.reversalReason").value("Regulatory cooling-off reversal"));

        // 7. Fail-closed Sharia violation (422) persists durable DENIED audit via REQUIRES_NEW and writes 0 rows
        String badCustomer = "cust-msf41-fail-" + UUID.randomUUID().toString().substring(0, 8);
        String badMandate = createMandate(agentToken, agentKey, badCustomer);
        String qardFailBody = jsonMapper.writeValueAsString(Map.ofEntries(
            Map.entry("contractType", "QARD_HASSAN"),
            Map.entry("customerId", badCustomer),
            Map.entry("mandateId", badMandate),
            Map.entry("assetCategory", "EQUIPMENT"),
            Map.entry("assetDescription", "Benevolent Loan With Disallowed Profit"),
            Map.entry("principalMinor", 100_000L),
            Map.entry("profitOrRentalMinor", 2_500L),
            Map.entry("currency", "AED"),
            Map.entry("shariaRuleVersion", "SB-MUR-2026.1"),
            Map.entry("supplierOwnershipVerified", true),
            Map.entry("fixedNonCompoundingPrice", true)
        ));
        mockMvc.perform(post("/api/v1/msf/orchestrations")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-fail-qard-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(qardFailBody))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("sharia_compliance_violation"));

        assertTrue(orchestrationRepository.findByCustomerId(badCustomer).isEmpty());
        assertTrue(
            auditLogRepository.findByEntityId(badMandate).stream()
                .anyMatch(r -> AuditService.OUTCOME_DENIED.equals(r.outcome())),
            "Expected durable REQUIRES_NEW DENIED audit record after Sharia compliance rollback"
        );

        // 8. 404 Not Found, 403 Mandate Violation, and 400 Bad Request handling
        mockMvc.perform(get("/api/v1/msf/orchestrations/orch-missing-404")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", "http://localhost/api/v1/msf/orchestrations/orch-missing-404", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("orchestration_not_found"));

        String unknownMandateBody = initiateBody.replace(mandateId, "mnd-does-not-exist");
        mockMvc.perform(post("/api/v1/msf/orchestrations")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-missing-mnd-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(unknownMandateBody))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("mandate_violation"));

        mockMvc.perform(post("/api/v1/msf/orchestrations")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/orchestrations", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-bad-req-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"contractType\":\"\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("bad_request"));

        // 9. Validate OpenAPI 3.1 + AsyncAPI 3.0 Draft 2020-12 contract schemas against LIVE emitted outbox events
        validateContractsAndOutboxEvents(orchestrationId);
    }

    private void validateContractsAndOutboxEvents(String orchestrationId) throws Exception {
        Path openApiPath = Path.of("docs/contracts/openapi/msf-product-orchestration-v1.yaml");
        Path asyncApiPath = Path.of("docs/contracts/asyncapi/msf-product-orchestration-events-v1.yaml");
        String openApiRaw = Files.readString(openApiPath, StandardCharsets.UTF_8);
        assertFalse(openApiRaw.contains("nullable: true"));
        JsonNode openApi = yamlMapper.readTree(openApiRaw);
        assertEquals("3.1.0", openApi.path("openapi").asText());
        assertEquals("https://json-schema.org/draft/2020-12/schema", openApi.path("jsonSchemaDialect").asText());
        assertNotNull(openApi.path("paths").get("/api/v1/msf/orchestrations"));
        assertNotNull(openApi.path("paths").get("/api/v1/msf/orchestrations/{orchestrationId}/reverse"));

        JsonNode asyncApi = yamlMapper.readTree(Files.readString(asyncApiPath, StandardCharsets.UTF_8));
        assertEquals("3.0.0", asyncApi.path("asyncapi").asText());
        JsonNode schemas = asyncApi.path("components").path("schemas");
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        Schema headersSchema = registry.getSchema(schemas.path("CloudEventsHeaders"));
        Map<String, Schema> payloadSchemas = Map.of(
            ShariaProductOrchestrationService.EVENT_ORCHESTRATION_INITIATED,
            registry.getSchema(schemas.path("ProductOrchestrationInitiatedPayload")),
            ShariaProductOrchestrationService.EVENT_ORCHESTRATION_BOOKED,
            registry.getSchema(schemas.path("ProductOrchestrationBookedPayload")),
            ShariaProductOrchestrationService.EVENT_ORCHESTRATION_SETTLED,
            registry.getSchema(schemas.path("ProductOrchestrationSettledPayload")),
            ShariaProductOrchestrationService.EVENT_ORCHESTRATION_REVERSED,
            registry.getSchema(schemas.path("ProductOrchestrationReversedPayload"))
        );

        List<MurabahaOutboxEvent> liveEvents = outboxPublisher.findByCaseId(orchestrationId).stream()
            .filter(e -> payloadSchemas.containsKey(e.ceType()))
            .toList();
        assertEquals(4, liveEvents.size(), "Expected 4 lifecycle CloudEvents for orchestration " + orchestrationId);
        for (MurabahaOutboxEvent evt : liveEvents) {
            String headerJson = jsonMapper.writeValueAsString(Map.of(
                "ce_id", evt.ceId(),
                "ce_type", evt.ceType(),
                "ce_specversion", evt.ceSpecVersion(),
                "ce_source", evt.ceSource(),
                "ce_time", evt.ceTime().toString(),
                "traceparent", evt.traceparent(),
                "mandateid", evt.mandateId()
            ));
            List<Error> hdrErrs = headersSchema.validate(headerJson, InputFormat.JSON);
            assertTrue(hdrErrs.isEmpty(), "Header validation failed for " + evt.ceType() + ": " + hdrErrs);
            List<Error> payloadErrs = payloadSchemas.get(evt.ceType()).validate(evt.payloadJson(), InputFormat.JSON);
            assertTrue(payloadErrs.isEmpty(), "Payload validation failed for " + evt.ceType() + ": " + payloadErrs);
        }
    }

    private String createMandate(String agentToken, KeyPair agentKey, String customerId) throws Exception {
        String body = jsonMapper.writeValueAsString(Map.of(
            "agentId", "agent-1",
            "customerId", customerId,
            "scopes", List.of("msf:orchestration:initiate", "msf:murabaha:request"),
            "maxFinancingMinor", 1_000_000L,
            "dailyAggregateCapMinor", 2_000_000L,
            "currency", "AED",
            "allowedAssetCategories", List.of("EQUIPMENT", "COMMODITY", "REAL_ESTATE", "VEHICLE"),
            "expiresAt", Instant.now().plusSeconds(86_400).toString()
        ));
        MvcResult res = mockMvc.perform(post("/api/v1/msf/mandates")
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", "http://localhost/api/v1/msf/mandates", agentToken, agentKey))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-mnd-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andExpect(header().string("Cache-Control", containsString("no-store")))
            .andReturn();
        return jsonMapper.readTree(res.getResponse().getContentAsString()).path("mandateId").asText();
    }

    private String issueDpopToken(String username, String password, KeyPair keyPair) throws Exception {
        ECPublicKey pub = (ECPublicKey) keyPair.getPublic();
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("x", base64UrlUnsigned(pub.getW().getAffineX(), 32));
        jwk.put("y", base64UrlUnsigned(pub.getW().getAffineY(), 32));
        String reqBody = jsonMapper.writeValueAsString(Map.of(
            "username", username,
            "password", password,
            "dpopJwk", jwk
        ));
        MvcResult res = mockMvc.perform(post("/oauth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(reqBody))
            .andExpect(status().isOk())
            .andReturn();
        return jsonMapper.readTree(res.getResponse().getContentAsString()).path("access_token").asText();
    }

    private KeyPair generateEcKeyPair() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        return gen.generateKeyPair();
    }

    private String buildDpopProof(String method, String htu, String accessToken, KeyPair keyPair) throws Exception {
        ECPublicKey pub = (ECPublicKey) keyPair.getPublic();
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("x", base64UrlUnsigned(pub.getW().getAffineX(), 32));
        jwk.put("y", base64UrlUnsigned(pub.getW().getAffineY(), 32));

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("typ", "dpop+jwt");
        header.put("alg", "ES256");
        header.put("jwk", jwk);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jti", UUID.randomUUID().toString());
        payload.put("htm", method);
        payload.put("htu", htu);
        payload.put("iat", Instant.now().getEpochSecond());
        if (accessToken != null) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            payload.put(
                "ath",
                Base64.getUrlEncoder().withoutPadding().encodeToString(
                    md.digest(accessToken.getBytes(StandardCharsets.UTF_8))
                )
            );
        }
        String encodedHeader = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(jsonMapper.writeValueAsBytes(header));
        String encodedPayload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(jsonMapper.writeValueAsBytes(payload));
        String signingInput = encodedHeader + "." + encodedPayload;

        Signature sig = Signature.getInstance("SHA256withECDSAinP1363Format");
        sig.initSign(keyPair.getPrivate());
        sig.update(signingInput.getBytes(StandardCharsets.UTF_8));
        String encodedSig = Base64.getUrlEncoder().withoutPadding().encodeToString(sig.sign());
        return signingInput + "." + encodedSig;
    }

    private static String base64UrlUnsigned(BigInteger value, int length) {
        byte[] raw = value.toByteArray();
        byte[] fixed = new byte[length];
        if (raw.length == length) {
            System.arraycopy(raw, 0, fixed, 0, length);
        } else if (raw.length > length) {
            System.arraycopy(raw, raw.length - length, fixed, 0, length);
        } else {
            System.arraycopy(raw, 0, fixed, length - raw.length, raw.length);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(fixed);
    }
}
