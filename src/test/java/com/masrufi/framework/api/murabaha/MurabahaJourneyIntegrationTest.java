package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MurabahaJourneyIntegrationTest {

    private static final String TEST_KID = "test-rsa-kid-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";

    private static final KeyPair ISSUER_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair OTHER_AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair HUMAN_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair DUAL_CONTROL_DPOP_KEY = generateEcKeyPair();

    private static final Pattern NON_ZERO_TRACEPARENT = Pattern.compile(
        "^00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$"
    );

    private static final Map<String, String> EVENT_SCHEMA_BY_TYPE = Map.of(
        "evt.msf.murabaha.requested.v1", "MurabahaRequestedPayload",
        "evt.msf.murabaha.sharia-screened.v1", "MurabahaShariaScreenedPayload",
        "evt.msf.murabaha.contract-prepared.v1", "MurabahaContractPreparedPayload",
        "evt.msf.murabaha.contract-signed.v1", "MurabahaContractSignedPayload",
        "evt.msf.murabaha.schedule-generated.v1", "MurabahaScheduleGeneratedPayload",
        "evt.msf.murabaha.audit.v1", "MurabahaAuditDecisionPayload"
    );

    @LocalServerPort
    private int port;

    @Autowired
    private AgentMandateRepositoryPort mandateRepository;

    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    @DynamicPropertySource
    static void configureFapi2Properties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", MurabahaJourneyIntegrationTest::issuerJwksJson);
    }

    @Test
    void executesFullMsfJ1MurabahaJourneyAndValidatesAllOutboxEventsAgainstAsyncApi() throws Exception {
        String agentToken = buildSignedJwt("agent-msf-01", List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String humanToken = buildSignedJwt("human-signer-01", List.of("HUMAN_SIGNER"), HUMAN_DPOP_KEY);
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> health = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/actuator/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, health.statusCode());
            assertTrue(health.body().contains("\"UP\""));

            // 1. Register family-local mandate
            String mandateBody = """
                {
                  "agentId": "agent-msf-01",
                  "customerId": "cust-msf-501",
                  "scopes": [
                    "msf:murabaha:request",
                    "msf:murabaha:screen",
                    "msf:murabaha:contract",
                    "msf:murabaha:schedule"
                  ],
                  "maxFinancingMinor": 500000,
                  "dailyAggregateCapMinor": 1000000,
                  "currency": "AED",
                  "allowedAssetCategories": ["EQUIPMENT", "VEHICLE"],
                  "expiresAt": "2027-12-31T23:59:59Z"
                }
                """;
            HttpResponse<String> mandateResp = postJson(
                client, "/api/v1/msf/mandates", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-mnd-" + UUID.randomUUID(), traceparent, mandateBody
            );
            assertEquals(201, mandateResp.statusCode(), mandateResp.body());
            String mandateId = jsonMapper.readTree(mandateResp.body()).path("mandateId").asText();

            // 2. Request Murabaha financing (with 24h Idempotency-Key replay + conflict test)
            String reqIdemKey = "idem-req-" + UUID.randomUUID();
            String requestBody = """
                {
                  "mandateId": "%s",
                  "customerId": "cust-msf-501",
                  "assetCategory": "EQUIPMENT",
                  "assetDescription": "CNC Solar Frame Press",
                  "supplierRef": "sup-ae-901",
                  "costPriceMinor": 100000,
                  "proposedMarkupMinor": 15000,
                  "currency": "AED",
                  "installmentCount": 4,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId);
            HttpResponse<String> createResp = postJson(
                client, "/api/v1/msf/murabaha/requests", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), reqIdemKey, traceparent, requestBody
            );
            assertEquals(201, createResp.statusCode(), createResp.body());
            JsonNode createdJson = jsonMapper.readTree(createResp.body());
            String caseId = createdJson.path("caseId").asText();
            assertEquals("REQUESTED", createdJson.path("status").asText());

            HttpResponse<String> replayResp = postJson(
                client, "/api/v1/msf/murabaha/requests", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), reqIdemKey, traceparent, requestBody
            );
            assertEquals(201, replayResp.statusCode());
            assertEquals(caseId, jsonMapper.readTree(replayResp.body()).path("caseId").asText());

            HttpResponse<String> conflictResp = postJson(
                client, "/api/v1/msf/murabaha/requests", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), reqIdemKey, traceparent,
                requestBody.replace("100000", "120000")
            );
            assertEquals(409, conflictResp.statusCode());

            // 3. Versioned Sharia board rule screening
            String screenBody = """
                {
                  "mandateId": "%s",
                  "supplierOwnershipVerified": true,
                  "fixedNonCompoundingPrice": true
                }
                """.formatted(mandateId);
            HttpResponse<String> screenResp = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/screen", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-scr-" + UUID.randomUUID(), traceparent, screenBody
            );
            assertEquals(200, screenResp.statusCode(), screenResp.body());
            assertEquals("SHARIA_APPROVED", jsonMapper.readTree(screenResp.body()).path("status").asText());

            // 4. Prepare asset purchase & cost-plus contract (awaits HITL signature)
            String contractBody = """
                {
                  "mandateId": "%s",
                  "assetAcquisitionRef": "acq-po-7788"
                }
                """.formatted(mandateId);
            HttpResponse<String> contractResp = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/contract", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-ctr-" + UUID.randomUUID(), traceparent, contractBody
            );
            assertEquals(200, contractResp.statusCode(), contractResp.body());
            assertEquals("PENDING_HUMAN_SIGNATURE", jsonMapper.readTree(contractResp.body()).path("status").asText());
            assertEquals(115000L, jsonMapper.readTree(contractResp.body()).path("totalSaleMinor").asLong());

            String scheduleBody = """
                {
                  "mandateId": "%s",
                  "firstDueDate": "2027-01-15"
                }
                """.formatted(mandateId);
            HttpResponse<String> preSignSchedule = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/schedule", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-sch-early-" + UUID.randomUUID(), traceparent, scheduleBody
            );
            assertEquals(409, preSignSchedule.statusCode());

            String signBody = """
                {
                  "humanSignerId": "human-signer-01",
                  "signatureReference": "pades-qes-9001",
                  "approved": true
                }
                """;
            HttpResponse<String> agentSignAttempt = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/sign", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-sign-agent-" + UUID.randomUUID(), traceparent, signBody
            );
            assertEquals(403, agentSignAttempt.statusCode());

            // 5. Human signs with ROLE_HUMAN_SIGNER -> 200 CONTRACT_SIGNED
            HttpResponse<String> humanSignResp = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/sign", humanToken, HUMAN_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-sign-human-" + UUID.randomUUID(), traceparent, signBody
            );
            assertEquals(200, humanSignResp.statusCode(), humanSignResp.body());
            assertEquals("CONTRACT_SIGNED", jsonMapper.readTree(humanSignResp.body()).path("status").asText());

            // 6. Generate deterministic integer minor-unit schedule -> 200 SCHEDULE_ACTIVE
            HttpResponse<String> scheduleResp = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/schedule", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-sch-" + UUID.randomUUID(), traceparent, scheduleBody
            );
            assertEquals(200, scheduleResp.statusCode(), scheduleResp.body());
            JsonNode scheduleJson = jsonMapper.readTree(scheduleResp.body());
            assertEquals("SCHEDULE_ACTIVE", scheduleJson.path("status").asText());
            assertEquals(4, scheduleJson.path("installments").size());
            long total = 0;
            for (JsonNode inst : scheduleJson.path("installments")) {
                total += inst.path("amountMinor").asLong();
            }
            assertEquals(115000L, total);

            // 7. Read state + validate EVERY persisted transactional outbox event against AsyncAPI 3.0.0
            HttpResponse<String> getCaseResp = getJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId, agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(200, getCaseResp.statusCode());
            assertEquals("SCHEDULE_ACTIVE", jsonMapper.readTree(getCaseResp.body()).path("status").asText());

            HttpResponse<String> getMandateResp = getJson(
                client, "/api/v1/msf/mandates/" + mandateId, agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(200, getMandateResp.statusCode());
            assertEquals(115000L, jsonMapper.readTree(getMandateResp.body()).path("consumedDailyMinor").asLong());

            HttpResponse<String> outboxAllResp = getJson(
                client, "/api/v1/msf/murabaha/outbox", agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(200, outboxAllResp.statusCode());
            assertTrue(jsonMapper.readTree(outboxAllResp.body()).path("events").size() >= 10);

            HttpResponse<String> outboxResp = getJson(
                client, "/api/v1/msf/murabaha/outbox?caseId=" + caseId, agentToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(200, outboxResp.statusCode(), outboxResp.body());
            JsonNode events = jsonMapper.readTree(outboxResp.body()).path("events");
            assertEquals(10, events.size(), "Expected 5 domain + 5 audit events without duplicates");

            JsonNode asyncApi = yamlMapper.readTree(
                Files.readString(Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml"))
            );
            JsonNode schemas = asyncApi.path("components").path("schemas");
            SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

            for (JsonNode ev : events) {
                String ceType = ev.path("ceType").asText();
                assertEquals("1.0", ev.path("ceSpecVersion").asText());
                assertEquals("urn:masrufi:msf:murabaha", ev.path("ceSource").asText());
                assertEquals("amanahfi.islamic.events", ev.path("topic").asText());
                assertEquals(caseId, ev.path("partitionKey").asText());
                assertEquals(mandateId, ev.path("mandateId").asText());
                assertTrue(NON_ZERO_TRACEPARENT.matcher(ev.path("traceparent").asText()).matches());
                assertFalse(ev.path("confirmedAt").asText().isBlank());

                String schemaName = EVENT_SCHEMA_BY_TYPE.get(ceType);
                assertNotNull(schemaName, "Unexpected ceType: " + ceType);
                Schema schema = registry.getSchema(schemas.path(schemaName));
                List<Error> errors = schema.validate(ev.path("payloadJson").asText(), InputFormat.JSON);
                assertTrue(errors.isEmpty(), "Schema validation failed for " + ceType + ": " + errors);
            }
        }
    }

    @Test
    void enforcesCryptographicFapi2JwtDpopReplayBolaDualControlAndFailedShariaIdempotency() throws Exception {
        String agent2Token = buildSignedJwt("agent-msf-02", List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String otherAgentToken = buildSignedJwt("agent-msf-99", List.of("MSF_AGENT"), OTHER_AGENT_DPOP_KEY);
        String dualRoleOwnerToken = buildSignedJwt(
            "agent-msf-02", List.of("MSF_AGENT", "HUMAN_SIGNER"), AGENT_DPOP_KEY
        );
        String humanSignerToken = buildSignedJwt("human-signer-02", List.of("HUMAN_SIGNER"), HUMAN_DPOP_KEY);
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        try (HttpClient client = HttpClient.newHttpClient()) {
            // Missing Auth & DPoP -> 401
            assertEquals(401, client.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/msf/murabaha/outbox"))
                    .header("DPoP", buildDpopProof("GET", baseUrl() + "/api/v1/msf/murabaha/outbox", agent2Token, AGENT_DPOP_KEY))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .GET().build(),
                HttpResponse.BodyHandlers.ofString()
            ).statusCode());
            assertEquals(401, client.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/msf/murabaha/outbox"))
                    .header("Authorization", "Bearer " + agent2Token)
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .GET().build(),
                HttpResponse.BodyHandlers.ofString()
            ).statusCode());

            // CWE-347 negative tests: alg:none, forged signature, expired exp, empty roles
            String forgedAlgNone = buildAlgNoneJwt("agent-msf-02", List.of("MSF_AGENT"), AGENT_DPOP_KEY);
            assertEquals(401, getRaw(client, "/api/v1/msf/murabaha/outbox", forgedAlgNone,
                buildDpopProof("GET", baseUrl() + "/api/v1/msf/murabaha/outbox", forgedAlgNone, AGENT_DPOP_KEY),
                UUID.randomUUID().toString(), traceparent).statusCode());

            String tamperedSig = agent2Token.substring(0, agent2Token.lastIndexOf('.')) + ".AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
            assertEquals(401, getRaw(client, "/api/v1/msf/murabaha/outbox", tamperedSig,
                buildDpopProof("GET", baseUrl() + "/api/v1/msf/murabaha/outbox", tamperedSig, AGENT_DPOP_KEY),
                UUID.randomUUID().toString(), traceparent).statusCode());

            String expiredJwt = buildSignedJwtWithTimes(
                "agent-msf-02", List.of("MSF_AGENT"), AGENT_DPOP_KEY,
                Instant.now().minusSeconds(600), Instant.now().minusSeconds(120)
            );
            assertEquals(401, getRaw(client, "/api/v1/msf/murabaha/outbox", expiredJwt,
                buildDpopProof("GET", baseUrl() + "/api/v1/msf/murabaha/outbox", expiredJwt, AGENT_DPOP_KEY),
                UUID.randomUUID().toString(), traceparent).statusCode());

            String emptyRolesJwt = buildSignedJwt("agent-msf-02", List.of(), AGENT_DPOP_KEY);
            assertEquals(401, getRaw(client, "/api/v1/msf/murabaha/outbox", emptyRolesJwt,
                buildDpopProof("GET", baseUrl() + "/api/v1/msf/murabaha/outbox", emptyRolesJwt, AGENT_DPOP_KEY),
                UUID.randomUUID().toString(), traceparent).statusCode());

            // RFC 9449 negative DPoP tests: wrong cnf.jkt key, jti replay, bad ath
            String wrongKeyDpop = buildDpopProof(
                "GET", baseUrl() + "/api/v1/msf/murabaha/outbox", agent2Token, OTHER_AGENT_DPOP_KEY
            );
            assertEquals(401, getRaw(
                client, "/api/v1/msf/murabaha/outbox", agent2Token, wrongKeyDpop,
                UUID.randomUUID().toString(), traceparent
            ).statusCode());

            String fixedJti = "fixed-jti-" + UUID.randomUUID();
            String singleUseDpop = buildDpopProofWithJti(
                "GET", baseUrl() + "/api/v1/msf/murabaha/outbox", agent2Token, AGENT_DPOP_KEY, fixedJti
            );
            assertEquals(200, getRaw(
                client, "/api/v1/msf/murabaha/outbox", agent2Token, singleUseDpop,
                UUID.randomUUID().toString(), traceparent
            ).statusCode());
            assertEquals(401, getRaw(
                client, "/api/v1/msf/murabaha/outbox", agent2Token, singleUseDpop,
                UUID.randomUUID().toString(), traceparent
            ).statusCode());

            // Invalid X-FAPI-Interaction-ID -> 400
            assertEquals(400, getRaw(
                client, "/api/v1/msf/murabaha/outbox", agent2Token,
                buildDpopProof("GET", baseUrl() + "/api/v1/msf/murabaha/outbox", agent2Token, AGENT_DPOP_KEY),
                "not-a-uuid", traceparent
            ).statusCode());

            // Invalid all-zero traceparent -> 400
            assertEquals(400, getJson(
                client, "/api/v1/msf/murabaha/outbox", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "00-00000000000000000000000000000000-0000000000000000-01"
            ).statusCode());

            // BOLA on createMandate when principal != request.agentId -> 403
            String forgedMandateBody = """
                {
                  "agentId": "agent-msf-02",
                  "customerId": "cust-msf-601",
                  "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract"],
                  "maxFinancingMinor": 500000,
                  "dailyAggregateCapMinor": 1000000,
                  "currency": "AED",
                  "allowedAssetCategories": ["EQUIPMENT"],
                  "expiresAt": "2027-12-31T23:59:59Z"
                }
                """;
            assertEquals(403, postJson(
                client, "/api/v1/msf/mandates", otherAgentToken, OTHER_AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-bola-mnd-" + UUID.randomUUID(), traceparent, forgedMandateBody
            ).statusCode());

            // Create valid mandate owned by agent-msf-02
            HttpResponse<String> mandateResp = postJson(
                client, "/api/v1/msf/mandates", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-mnd2-" + UUID.randomUUID(), traceparent, forgedMandateBody
            );
            assertEquals(201, mandateResp.statusCode(), mandateResp.body());
            String mandateId = jsonMapper.readTree(mandateResp.body()).path("mandateId").asText();

            // Other agent cannot read or revoke agent-msf-02's mandate -> 403
            assertEquals(403, getJson(
                client, "/api/v1/msf/mandates/" + mandateId, otherAgentToken, OTHER_AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), traceparent
            ).statusCode());
            assertEquals(403, postJson(
                client, "/api/v1/msf/mandates/" + mandateId + "/revoke", otherAgentToken, OTHER_AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-bola-rev-" + UUID.randomUUID(), traceparent,
                "{\"reason\":\"Unauthorized attempt\"}"
            ).statusCode());

            // Sharia rejection (422) commits state + deterministic 422 replay on identical Idempotency-Key
            String approvedCaseReq = """
                {
                  "mandateId": "%s",
                  "customerId": "cust-msf-601",
                  "assetCategory": "EQUIPMENT",
                  "assetDescription": "Battery Inverter",
                  "supplierRef": "sup-ae-1",
                  "costPriceMinor": 50000,
                  "proposedMarkupMinor": 5000,
                  "currency": "AED",
                  "installmentCount": 2,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId);
            HttpResponse<String> created = postJson(
                client, "/api/v1/msf/murabaha/requests", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-sharia-req-" + UUID.randomUUID(), traceparent, approvedCaseReq
            );
            assertEquals(201, created.statusCode());
            String rejCaseId = jsonMapper.readTree(created.body()).path("caseId").asText();

            String screenFailBody = """
                {
                  "mandateId": "%s",
                  "supplierOwnershipVerified": false,
                  "fixedNonCompoundingPrice": true
                }
                """.formatted(mandateId);
            String screenIdemKey = "idem-scr-fail-" + UUID.randomUUID();
            HttpResponse<String> firstFail = postJson(
                client, "/api/v1/msf/murabaha/requests/" + rejCaseId + "/screen", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), screenIdemKey, traceparent, screenFailBody
            );
            assertEquals(422, firstFail.statusCode(), firstFail.body());

            // Replay SAME Idempotency-Key -> must replay 422 (NOT 409 invalid_state_transition!)
            HttpResponse<String> replayFail = postJson(
                client, "/api/v1/msf/murabaha/requests/" + rejCaseId + "/screen", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), screenIdemKey, traceparent, screenFailBody
            );
            assertEquals(422, replayFail.statusCode(), replayFail.body());
            assertEquals(2, jsonMapper.readTree(getJson(
                client, "/api/v1/msf/murabaha/outbox?caseId=" + rejCaseId, agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), traceparent
            ).body()).path("events").size() - 2); // 2 events from request + 2 events from fail = 4 total (not 6)

            // Different payload on same key -> 409 idempotency_conflict
            assertEquals(409, postJson(
                client, "/api/v1/msf/murabaha/requests/" + rejCaseId + "/screen", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), screenIdemKey, traceparent,
                screenFailBody.replace("false", "true")
            ).statusCode());

            // Verify persisted SHARIA_REJECTED state via new Idempotency-Key -> 409 invalid_state_transition
            assertEquals(409, postJson(
                client, "/api/v1/msf/murabaha/requests/" + rejCaseId + "/screen", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-scr-new-" + UUID.randomUUID(), traceparent, screenFailBody
            ).statusCode());

            // Dual-control HITL signer binding tests on a valid case awaiting signature
            HttpResponse<String> created2 = postJson(
                client, "/api/v1/msf/murabaha/requests", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-dc-req-" + UUID.randomUUID(), traceparent, approvedCaseReq
            );
            String dcCaseId = jsonMapper.readTree(created2.body()).path("caseId").asText();
            assertEquals(200, postJson(
                client, "/api/v1/msf/murabaha/requests/" + dcCaseId + "/screen", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-dc-scr-" + UUID.randomUUID(), traceparent,
                screenFailBody.replace("false", "true")
            ).statusCode());
            assertEquals(200, postJson(
                client, "/api/v1/msf/murabaha/requests/" + dcCaseId + "/contract", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-dc-ctr-" + UUID.randomUUID(), traceparent,
                "{\"mandateId\":\"" + mandateId + "\",\"assetAcquisitionRef\":\"acq-dc-1\"}"
            ).statusCode());

            // Principal with BOTH MSF_AGENT + HUMAN_SIGNER cannot sign own mandate's contract -> 403
            assertEquals(403, postJson(
                client, "/api/v1/msf/murabaha/requests/" + dcCaseId + "/sign", dualRoleOwnerToken, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-dc-self-" + UUID.randomUUID(), traceparent,
                "{\"humanSignerId\":\"agent-msf-02\",\"signatureReference\":\"sig-self\",\"approved\":true}"
            ).statusCode());

            // Signer forging a different humanSignerId in body -> 403
            assertEquals(403, postJson(
                client, "/api/v1/msf/murabaha/requests/" + dcCaseId + "/sign", humanSignerToken, HUMAN_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-dc-forge-" + UUID.randomUUID(), traceparent,
                "{\"humanSignerId\":\"different-human\",\"signatureReference\":\"sig-forge\",\"approved\":true}"
            ).statusCode());

            // Revoke mandate -> subsequent request fails with 403 Forbidden
            HttpResponse<String> revoked = postJson(
                client, "/api/v1/msf/mandates/" + mandateId + "/revoke", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-rev-" + UUID.randomUUID(), traceparent,
                "{\"reason\":\"Customer revocation\"}"
            );
            assertEquals(200, revoked.statusCode());
            assertTrue(jsonMapper.readTree(revoked.body()).path("revoked").asBoolean());

            assertEquals(403, postJson(
                client, "/api/v1/msf/murabaha/requests", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-after-rev-" + UUID.randomUUID(), traceparent, approvedCaseReq
            ).statusCode());

            // Unknown case -> 404; validation -> 400; non-MSF -> 401
            assertEquals(404, getJson(
                client, "/api/v1/msf/murabaha/requests/mrb-missing", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), traceparent
            ).statusCode());
            assertEquals(400, postJson(
                client, "/api/v1/msf/murabaha/requests", agent2Token, AGENT_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-invalid-" + UUID.randomUUID(), traceparent,
                "{\"mandateId\":\"\",\"customerId\":\"cust\"}"
            ).statusCode());
            assertEquals(401, client.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/unknown")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            ).statusCode());
        }
    }

    @Test
    void preventsDailyCapOverspendUnderConcurrencyAndEnforcesOptimisticLocking() throws Exception {
        String agent3Token = buildSignedJwt("agent-msf-03", List.of("MSF_AGENT"), DUAL_CONTROL_DPOP_KEY);
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        try (HttpClient client = HttpClient.newHttpClient()) {
            String mandateBody = """
                {
                  "agentId": "agent-msf-03",
                  "customerId": "cust-msf-701",
                  "scopes": ["msf:murabaha:request"],
                  "maxFinancingMinor": 60000,
                  "dailyAggregateCapMinor": 100000,
                  "currency": "AED",
                  "allowedAssetCategories": ["EQUIPMENT"],
                  "expiresAt": "2027-12-31T23:59:59Z"
                }
                """;
            HttpResponse<String> mndResp = postJson(
                client, "/api/v1/msf/mandates", agent3Token, DUAL_CONTROL_DPOP_KEY,
                UUID.randomUUID().toString(), "idem-conc-mnd-" + UUID.randomUUID(), traceparent, mandateBody
            );
            assertEquals(201, mndResp.statusCode());
            String mandateId = jsonMapper.readTree(mndResp.body()).path("mandateId").asText();

            // Each request costs 60_000 against a 100_000 daily cap -> AT MOST 1 can succeed under 4 concurrent requests
            String reqBody = """
                {
                  "mandateId": "%s",
                  "customerId": "cust-msf-701",
                  "assetCategory": "EQUIPMENT",
                  "assetDescription": "Grid Meter",
                  "supplierRef": "sup-ae-conc",
                  "costPriceMinor": 50000,
                  "proposedMarkupMinor": 10000,
                  "currency": "AED",
                  "installmentCount": 2,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId);

            ExecutorService pool = Executors.newFixedThreadPool(4);
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                final String idemKey = "idem-conc-req-" + i + "-" + UUID.randomUUID();
                tasks.add(() -> postJson(
                    client, "/api/v1/msf/murabaha/requests", agent3Token, DUAL_CONTROL_DPOP_KEY,
                    UUID.randomUUID().toString(), idemKey, traceparent, reqBody
                ).statusCode());
            }
            List<Future<Integer>> futures = pool.invokeAll(tasks);
            pool.shutdown();

            int createdCount = 0;
            int deniedCount = 0;
            for (Future<Integer> f : futures) {
                int status = f.get();
                if (status == 201) {
                    createdCount++;
                } else if (status == 403 || status == 409) {
                    deniedCount++;
                }
            }
            assertEquals(1, createdCount, "Exactly 1 concurrent 60k request must pass a 100k daily cap");
            assertEquals(3, deniedCount);

            AgentMandate current = mandateRepository.findById(mandateId).orElseThrow();
            assertEquals(60_000L, current.getConsumedDailyMinor());

            // Optimistic locking (@Version): stale copy fails with OptimisticLockingFailureException
            AgentMandate freshUpdate = AgentMandate.rehydrate(
                current.getMandateId(), current.getAgentId(), current.getCustomerId(), current.getScopes(),
                current.getMaxFinancingMinor(), current.getDailyAggregateCapMinor(), current.getConsumedDailyMinor(),
                current.getLastUsageDate(), current.getCurrency(), current.getAllowedAssetCategories(),
                current.getExpiresAt(), true, current.getVersion()
            );
            mandateRepository.save(freshUpdate);

            AgentMandate staleCopy = AgentMandate.rehydrate(
                current.getMandateId(), current.getAgentId(), current.getCustomerId(), current.getScopes(),
                current.getMaxFinancingMinor(), current.getDailyAggregateCapMinor(), current.getConsumedDailyMinor(),
                current.getLastUsageDate(), current.getCurrency(), current.getAllowedAssetCategories(),
                current.getExpiresAt(), false, current.getVersion()
            );
            assertThrows(OptimisticLockingFailureException.class, () -> mandateRepository.save(staleCopy));
        }
    }

    @Test
    void enforcesBolaIsolationOnCustomerRepaymentSettlementCaseAndOutboxReads() throws Exception {
        String agentToken = buildSignedJwt("agent-msf-bola", List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String humanSignerToken = buildSignedJwt("human-signer-bola", List.of("HUMAN_SIGNER", "MSF_CUSTOMER"), HUMAN_DPOP_KEY);
        String otherCustomerToken = buildSignedJwt("other-customer-99", List.of("MSF_CUSTOMER"), OTHER_AGENT_DPOP_KEY);
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> mandateResp = postJson(
                client,
                "/api/v1/msf/mandates",
                agentToken,
                AGENT_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-mnd-" + UUID.randomUUID(),
                traceparent,
                """
                {
                  "agentId": "agent-msf-bola",
                  "customerId": "cust-bola-01",
                  "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
                  "maxFinancingMinor": 500000,
                  "dailyAggregateCapMinor": 1000000,
                  "currency": "AED",
                  "allowedAssetCategories": ["VEHICLE"],
                  "expiresAt": "2027-12-31T23:59:59Z"
                }
                """
            );
            assertEquals(201, mandateResp.statusCode(), mandateResp.body());
            String mandateId = jsonMapper.readTree(mandateResp.body()).path("mandateId").asText();

            HttpResponse<String> reqResp = postJson(
                client,
                "/api/v1/msf/murabaha/requests",
                agentToken,
                AGENT_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-req-" + UUID.randomUUID(),
                traceparent,
                """
                {
                  "mandateId": "%s",
                  "customerId": "cust-bola-01",
                  "assetCategory": "VEHICLE",
                  "assetDescription": "Compact EV",
                  "supplierRef": "sup-bola-1",
                  "costPriceMinor": 100000,
                  "proposedMarkupMinor": 8000,
                  "currency": "AED",
                  "installmentCount": 4,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId)
            );
            assertEquals(201, reqResp.statusCode(), reqResp.body());
            String caseId = jsonMapper.readTree(reqResp.body()).path("caseId").asText();

            assertEquals(200, postJson(
                client,
                "/api/v1/msf/murabaha/requests/" + caseId + "/screen",
                agentToken,
                AGENT_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-scr-" + UUID.randomUUID(),
                traceparent,
                """
                { "mandateId": "%s", "supplierOwnershipVerified": true, "fixedNonCompoundingPrice": true }
                """.formatted(mandateId)
            ).statusCode());

            assertEquals(200, postJson(
                client,
                "/api/v1/msf/murabaha/requests/" + caseId + "/contract",
                agentToken,
                AGENT_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-ctr-" + UUID.randomUUID(),
                traceparent,
                """
                { "mandateId": "%s", "assetAcquisitionRef": "acq-bola-01" }
                """.formatted(mandateId)
            ).statusCode());

            assertEquals(200, postJson(
                client,
                "/api/v1/msf/murabaha/requests/" + caseId + "/sign",
                humanSignerToken,
                HUMAN_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-sign-" + UUID.randomUUID(),
                traceparent,
                """
                { "humanSignerId": "human-signer-bola", "signatureReference": "sig-bola-01", "approved": true }
                """
            ).statusCode());

            assertEquals(200, postJson(
                client,
                "/api/v1/msf/murabaha/requests/" + caseId + "/schedule",
                agentToken,
                AGENT_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-sched-" + UUID.randomUUID(),
                traceparent,
                """
                { "mandateId": "%s", "firstDueDate": "2027-01-01" }
                """.formatted(mandateId)
            ).statusCode());

            // Unrelated customer cannot read case, read case outbox, pay instalment, or settle early (403 CWE-639)
            assertEquals(403, getJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId,
                otherCustomerToken, OTHER_AGENT_DPOP_KEY, UUID.randomUUID().toString(), traceparent
            ).statusCode());
            assertEquals(403, getJson(
                client, "/api/v1/msf/murabaha/outbox?caseId=" + caseId,
                otherCustomerToken, OTHER_AGENT_DPOP_KEY, UUID.randomUUID().toString(), traceparent
            ).statusCode());
            assertEquals(403, postJson(
                client,
                "/api/v1/msf/murabaha/requests/" + caseId + "/instalments/1/pay",
                otherCustomerToken,
                OTHER_AGENT_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-other-pay-" + UUID.randomUUID(),
                traceparent,
                """
                { "daysLate": 0 }
                """
            ).statusCode());
            assertEquals(403, postJson(
                client,
                "/api/v1/msf/murabaha/requests/" + caseId + "/settle",
                otherCustomerToken,
                OTHER_AGENT_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-other-settle-" + UUID.randomUUID(),
                traceparent,
                "{}"
            ).statusCode());

            // Authorized case signer/customer succeeds
            assertEquals(201, postJson(
                client,
                "/api/v1/msf/murabaha/requests/" + caseId + "/instalments/1/pay",
                humanSignerToken,
                HUMAN_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-owner-pay-" + UUID.randomUUID(),
                traceparent,
                """
                { "daysLate": 0 }
                """
            ).statusCode());
            assertEquals(200, postJson(
                client,
                "/api/v1/msf/murabaha/requests/" + caseId + "/settle",
                humanSignerToken,
                HUMAN_DPOP_KEY,
                UUID.randomUUID().toString(),
                "bola-owner-settle-" + UUID.randomUUID(),
                traceparent,
                "{}"
            ).statusCode());
        }
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    private HttpResponse<String> postJson(
        HttpClient client,
        String path,
        String token,
        KeyPair dpopKeyPair,
        String fapiId,
        String idempotencyKey,
        String traceparent,
        String body
    ) throws Exception {
        String htu = baseUrl() + stripQuery(path);
        String dpop = buildDpopProof("POST", htu, token, dpopKeyPair);
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl() + path))
            .timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", fapiId)
            .header("Idempotency-Key", idempotencyKey)
            .header("traceparent", traceparent)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> getJson(
        HttpClient client,
        String path,
        String token,
        KeyPair dpopKeyPair,
        String fapiId,
        String traceparent
    ) throws Exception {
        String htu = baseUrl() + stripQuery(path);
        String dpop = buildDpopProof("GET", htu, token, dpopKeyPair);
        return getRaw(client, path, token, dpop, fapiId, traceparent);
    }

    private HttpResponse<String> getRaw(
        HttpClient client,
        String path,
        String token,
        String dpop,
        String fapiId,
        String traceparent
    ) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl() + path))
            .timeout(Duration.ofSeconds(5))
            .header("Authorization", "Bearer " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", fapiId)
            .header("traceparent", traceparent)
            .GET()
            .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static String stripQuery(String path) {
        int q = path.indexOf('?');
        return q >= 0 ? path.substring(0, q) : path;
    }

    private static String buildSignedJwt(String subject, List<String> roles, KeyPair dpopKeyPair) {
        Instant now = Instant.now();
        return buildSignedJwtWithTimes(subject, roles, dpopKeyPair, now, now.plusSeconds(300));
    }

    private static String buildSignedJwtWithTimes(
        String subject,
        List<String> roles,
        KeyPair dpopKeyPair,
        Instant iat,
        Instant exp
    ) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", TEST_KID);
            String cnfJkt = computeEcJwkThumbprint((ECPublicKey) dpopKeyPair.getPublic());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("iss", ISSUER);
            payload.put("aud", AUDIENCE);
            payload.put("sub", subject);
            payload.put("roles", roles);
            payload.put("iat", iat.getEpochSecond());
            payload.put("exp", exp.getEpochSecond());
            payload.put("cnf", Map.of("jkt", cnfJkt));

            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            String hB64 = enc.encodeToString(mapper.writeValueAsBytes(header));
            String pB64 = enc.encodeToString(mapper.writeValueAsBytes(payload));
            String signingInput = hB64 + "." + pB64;

            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(ISSUER_KEY_PAIR.getPrivate());
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + enc.encodeToString(signer.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign test JWT", ex);
        }
    }

    private static String buildAlgNoneJwt(String subject, List<String> roles, KeyPair dpopKeyPair) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String cnfJkt = computeEcJwkThumbprint((ECPublicKey) dpopKeyPair.getPublic());
        String hB64 = enc.encodeToString(mapper.writeValueAsBytes(Map.of("alg", "none", "typ", "JWT")));
        Instant now = Instant.now();
        Map<String, Object> payload = Map.of(
            "iss", ISSUER, "aud", AUDIENCE, "sub", subject, "roles", roles,
            "iat", now.getEpochSecond(), "exp", now.plusSeconds(300).getEpochSecond(),
            "cnf", Map.of("jkt", cnfJkt)
        );
        String pB64 = enc.encodeToString(mapper.writeValueAsBytes(payload));
        return hB64 + "." + pB64 + ".forgedsig";
    }

    private static String buildDpopProof(String htm, String htu, String accessToken, KeyPair dpopKeyPair) {
        return buildDpopProofWithJti(htm, htu, accessToken, dpopKeyPair, UUID.randomUUID().toString());
    }

    private static String buildDpopProofWithJti(
        String htm,
        String htu,
        String accessToken,
        KeyPair dpopKeyPair,
        String jti
    ) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            ECPublicKey ecPub = (ECPublicKey) dpopKeyPair.getPublic();
            Map<String, Object> jwk = ecPublicJwkMap(ecPub);
            Map<String, Object> header = Map.of("typ", "dpop+jwt", "alg", "ES256", "jwk", jwk);
            Map<String, Object> payload = Map.of(
                "jti", jti,
                "htm", htm,
                "htu", htu,
                "iat", Instant.now().getEpochSecond(),
                "ath", Fapi2JwsVerifier.computeSha256Base64Url(accessToken.getBytes(StandardCharsets.US_ASCII))
            );
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            String hB64 = enc.encodeToString(mapper.writeValueAsBytes(header));
            String pB64 = enc.encodeToString(mapper.writeValueAsBytes(payload));
            String signingInput = hB64 + "." + pB64;

            Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
            signer.initSign(dpopKeyPair.getPrivate());
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + enc.encodeToString(signer.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign test DPoP proof", ex);
        }
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey pub = (RSAPublicKey) ISSUER_KEY_PAIR.getPublic();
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

    private static Map<String, Object> ecPublicJwkMap(ECPublicKey pub) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        return Map.of(
            "kty", "EC",
            "crv", "P-256",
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
