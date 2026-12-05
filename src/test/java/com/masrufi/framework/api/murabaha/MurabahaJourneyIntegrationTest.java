package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MurabahaJourneyIntegrationTest {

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

    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    @Test
    void executesFullMsfJ1MurabahaJourneyAndValidatesAllOutboxEventsAgainstAsyncApi() throws Exception {
        String agentToken = buildStructuredToken("agent-msf-01", "MSF_AGENT");
        String humanToken = buildStructuredToken("human-signer-01", "HUMAN_SIGNER");
        String dpopProof = buildDpopProof("POST", "https://api.masrufi.example/api/v1/msf");
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        try (HttpClient client = HttpClient.newHttpClient()) {
            // Health check unauthenticated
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
                client, "/api/v1/msf/mandates", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-mnd-" + UUID.randomUUID(), traceparent, mandateBody
            );
            assertEquals(201, mandateResp.statusCode(), mandateResp.body());
            String mandateId = jsonMapper.readTree(mandateResp.body()).path("mandateId").asText();

            // 2. Request Murabaha financing (with Idempotency-Key replay + conflict test)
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
                client, "/api/v1/msf/murabaha/requests", agentToken, dpopProof,
                UUID.randomUUID().toString(), reqIdemKey, traceparent, requestBody
            );
            assertEquals(201, createResp.statusCode(), createResp.body());
            JsonNode createdJson = jsonMapper.readTree(createResp.body());
            String caseId = createdJson.path("caseId").asText();
            assertEquals("REQUESTED", createdJson.path("status").asText());

            // 24h Idempotency replay returns identical caseId
            HttpResponse<String> replayResp = postJson(
                client, "/api/v1/msf/murabaha/requests", agentToken, dpopProof,
                UUID.randomUUID().toString(), reqIdemKey, traceparent, requestBody
            );
            assertEquals(201, replayResp.statusCode());
            assertEquals(caseId, jsonMapper.readTree(replayResp.body()).path("caseId").asText());

            // Different payload with same Idempotency-Key -> 409 Conflict
            HttpResponse<String> conflictResp = postJson(
                client, "/api/v1/msf/murabaha/requests", agentToken, dpopProof,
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
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/screen", agentToken, dpopProof,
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
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/contract", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-ctr-" + UUID.randomUUID(), traceparent, contractBody
            );
            assertEquals(200, contractResp.statusCode(), contractResp.body());
            assertEquals("PENDING_HUMAN_SIGNATURE", jsonMapper.readTree(contractResp.body()).path("status").asText());
            assertEquals(115000L, jsonMapper.readTree(contractResp.body()).path("totalSaleMinor").asLong());

            // Fail-closed: cannot schedule before HITL human signature -> 409
            String scheduleBody = """
                {
                  "mandateId": "%s",
                  "firstDueDate": "2027-01-15"
                }
                """.formatted(mandateId);
            HttpResponse<String> preSignSchedule = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/schedule", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-sch-early-" + UUID.randomUUID(), traceparent, scheduleBody
            );
            assertEquals(409, preSignSchedule.statusCode());

            // Fail-closed RBAC: autonomous AGENT cannot sign -> 403 Forbidden
            String signBody = """
                {
                  "humanSignerId": "human-signer-01",
                  "signatureReference": "pades-qes-9001",
                  "approved": true
                }
                """;
            HttpResponse<String> agentSignAttempt = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/sign", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-sign-agent-" + UUID.randomUUID(), traceparent, signBody
            );
            assertEquals(403, agentSignAttempt.statusCode());

            // 5. Human signs with ROLE_HUMAN_SIGNER -> 200 CONTRACT_SIGNED
            HttpResponse<String> humanSignResp = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/sign", humanToken, dpopProof,
                UUID.randomUUID().toString(), "idem-sign-human-" + UUID.randomUUID(), traceparent, signBody
            );
            assertEquals(200, humanSignResp.statusCode(), humanSignResp.body());
            assertEquals("CONTRACT_SIGNED", jsonMapper.readTree(humanSignResp.body()).path("status").asText());

            // 6. Generate deterministic integer minor-unit schedule -> 200 SCHEDULE_ACTIVE
            HttpResponse<String> scheduleResp = postJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId + "/schedule", agentToken, dpopProof,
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

            // 7. Validate EVERY emitted outbox event JSON against AsyncAPI 3.0.0 schema
            HttpResponse<String> getCaseResp = getJson(
                client, "/api/v1/msf/murabaha/requests/" + caseId, agentToken, dpopProof,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(200, getCaseResp.statusCode());
            assertEquals("SCHEDULE_ACTIVE", jsonMapper.readTree(getCaseResp.body()).path("status").asText());

            HttpResponse<String> getMandateResp = getJson(
                client, "/api/v1/msf/mandates/" + mandateId, agentToken, dpopProof,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(200, getMandateResp.statusCode());
            assertEquals(115000L, jsonMapper.readTree(getMandateResp.body()).path("consumedDailyMinor").asLong());

            HttpResponse<String> outboxAllResp = getJson(
                client, "/api/v1/msf/murabaha/outbox", agentToken, dpopProof,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(200, outboxAllResp.statusCode());
            assertTrue(jsonMapper.readTree(outboxAllResp.body()).path("events").size() >= 10);

            HttpResponse<String> outboxResp = getJson(
                client, "/api/v1/msf/murabaha/outbox?caseId=" + caseId, agentToken, dpopProof,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(200, outboxResp.statusCode(), outboxResp.body());
            JsonNode events = jsonMapper.readTree(outboxResp.body()).path("events");
            // 5 domain events + 5 audit events = 10 events for the single journey (no duplicate from replay!)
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
    void enforcesFapi2SecurityHeadersFailClosedShariaVersionAndMandateRevocation() throws Exception {
        String agentToken = buildStructuredToken("agent-msf-02", "MSF_AGENT");
        String dpopProof = buildDpopProof("POST", "https://api.masrufi.example/api/v1/msf");
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        try (HttpClient client = HttpClient.newHttpClient()) {
            // Missing Authorization -> 401
            HttpResponse<String> noAuth = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/msf/murabaha/outbox"))
                    .header("DPoP", dpopProof)
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(401, noAuth.statusCode());
            assertTrue(noAuth.headers().firstValue("Content-Type").orElse("").contains("application/problem+json"));

            // Missing DPoP -> 401
            HttpResponse<String> noDpop = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/msf/murabaha/outbox"))
                    .header("Authorization", "Bearer " + agentToken)
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(401, noDpop.statusCode());

            // Invalid X-FAPI-Interaction-ID -> 400
            HttpResponse<String> badFapi = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/msf/murabaha/outbox"))
                    .header("Authorization", "Bearer " + agentToken)
                    .header("DPoP", dpopProof)
                    .header("X-FAPI-Interaction-ID", "not-a-uuid")
                    .GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(400, badFapi.statusCode());

            // Invalid all-zero traceparent -> 400
            HttpResponse<String> zeroTrace = getJson(
                client, "/api/v1/msf/murabaha/outbox", agentToken, dpopProof,
                UUID.randomUUID().toString(), "00-00000000000000000000000000000000-0000000000000000-01"
            );
            assertEquals(400, zeroTrace.statusCode());

            // Register mandate, create request with DRAFT rule version, verify 422 fail-closed screening
            String mandateBody = """
                {
                  "agentId": "agent-msf-02",
                  "customerId": "cust-msf-601",
                  "scopes": ["msf:murabaha:request", "msf:murabaha:screen"],
                  "maxFinancingMinor": 500000,
                  "dailyAggregateCapMinor": 1000000,
                  "currency": "AED",
                  "allowedAssetCategories": ["EQUIPMENT"],
                  "expiresAt": "2027-12-31T23:59:59Z"
                }
                """;
            HttpResponse<String> mandateResp = postJson(
                client, "/api/v1/msf/mandates", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-mnd2-" + UUID.randomUUID(), traceparent, mandateBody
            );
            assertEquals(201, mandateResp.statusCode());
            String mandateId = jsonMapper.readTree(mandateResp.body()).path("mandateId").asText();

            String draftCaseReq = """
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
                  "shariaRuleVersion": "SB-MUR-2025.0-DRAFT"
                }
                """.formatted(mandateId);
            HttpResponse<String> created = postJson(
                client, "/api/v1/msf/murabaha/requests", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-draft-" + UUID.randomUUID(), traceparent, draftCaseReq
            );
            assertEquals(201, created.statusCode());
            String draftCaseId = jsonMapper.readTree(created.body()).path("caseId").asText();

            String screenBody = """
                {
                  "mandateId": "%s",
                  "supplierOwnershipVerified": true,
                  "fixedNonCompoundingPrice": true
                }
                """.formatted(mandateId);
            HttpResponse<String> screened = postJson(
                client, "/api/v1/msf/murabaha/requests/" + draftCaseId + "/screen", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-scr-draft-" + UUID.randomUUID(), traceparent, screenBody
            );
            assertEquals(422, screened.statusCode());

            // Revoke mandate -> subsequent request fails with 403 Forbidden
            HttpResponse<String> revoked = postJson(
                client, "/api/v1/msf/mandates/" + mandateId + "/revoke", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-rev-" + UUID.randomUUID(), traceparent,
                "{\"reason\":\"Customer revocation\"}"
            );
            assertEquals(200, revoked.statusCode());
            assertTrue(jsonMapper.readTree(revoked.body()).path("revoked").asBoolean());

            HttpResponse<String> postRevokeAttempt = postJson(
                client, "/api/v1/msf/murabaha/requests", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-after-rev-" + UUID.randomUUID(), traceparent, draftCaseReq
            );
            assertEquals(403, postRevokeAttempt.statusCode());

            // Malformed bearer token & missing subject/roles -> 401; unknown case -> 404; validation -> 400
            HttpResponse<String> badJwt = getJson(
                client, "/api/v1/msf/murabaha/outbox", "not-a-jwt", dpopProof,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(401, badJwt.statusCode());

            HttpResponse<String> emptyRoles = getJson(
                client, "/api/v1/msf/murabaha/outbox",
                buildStructuredToken("agent-msf-02", ""), dpopProof,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(401, emptyRoles.statusCode());

            HttpResponse<String> missingCase = getJson(
                client, "/api/v1/msf/murabaha/requests/mrb-missing", agentToken, dpopProof,
                UUID.randomUUID().toString(), traceparent
            );
            assertEquals(404, missingCase.statusCode());

            HttpResponse<String> invalidPayload = postJson(
                client, "/api/v1/msf/murabaha/requests", agentToken, dpopProof,
                UUID.randomUUID().toString(), "idem-invalid-" + UUID.randomUUID(), traceparent,
                "{\"mandateId\":\"\",\"customerId\":\"cust\"}"
            );
            assertEquals(400, invalidPayload.statusCode());

            HttpResponse<String> nonMsfRoute = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/unknown")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(401, nonMsfRoute.statusCode());
        }
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    private HttpResponse<String> postJson(
        HttpClient client,
        String path,
        String token,
        String dpop,
        String fapiId,
        String idempotencyKey,
        String traceparent,
        String body
    ) throws Exception {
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

    private static String buildStructuredToken(String subject, String role) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(
            ("{\"sub\":\"" + subject + "\",\"roles\":[\"" + role + "\"]}").getBytes(StandardCharsets.UTF_8)
        );
        return header + "." + payload + ".test-sig";
    }

    private static String buildDpopProof(String htm, String htu) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"typ\":\"dpop+jwt\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(
            ("{\"jti\":\"" + UUID.randomUUID() + "\",\"htm\":\"" + htm + "\",\"htu\":\"" + htu + "\"}")
                .getBytes(StandardCharsets.UTF_8)
        );
        return header + "." + payload + ".dpop-proof";
    }
}
