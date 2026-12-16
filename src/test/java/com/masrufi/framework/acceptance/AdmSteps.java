package com.masrufi.framework.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.masrufi.framework.acceptance.ParameterTypes.MoneyAmount;
import com.masrufi.framework.application.murabaha.ContractCompatibilityProperties;
import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import io.cucumber.java.After;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.opentest4j.TestAbortedException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * TOGAF ADM step definitions: live OpenAPI conformance for @adm-g @mvp-v0.1,
 * plus typed stubs for frozen ADM phases (A/B/C/D/H/Preliminary/AsyncAPI v0.2).
 */
public class AdmSteps {

    private static final Set<String> HTTP_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Pattern NON_ZERO_TRACEPARENT = Pattern.compile(
        "^00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$"
    );
    private static final Pattern RAW_SECRET_LEAK_PATTERN = Pattern.compile(
        "(eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{4,}|-----BEGIN [A-Z ]*PRIVATE KEY-----|Bearer\\s+[A-Za-z0-9._-]{12,})"
    );

    private final RequestMappingHandlerMapping handlerMapping;
    private final MsfScenarioState state;
    private final ContractCompatibilityProperties contractCompatibilityProperties;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    private Set<String> documentedOperations = Set.of();
    private Set<String> exposedOperations = Set.of();
    private List<String> missingSchemaRefs = List.of();
    private String engagedKillSwitchAgent;
    private List<String> asyncApiValidationErrors = List.of();
    private int asyncApiValidatedEventCount;
    private Path openApiBaselinePath;
    private Path openApiCandidatePath;
    private List<String> openApiBreakingChanges = List.of();

    public AdmSteps(
        @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping,
        MsfScenarioState state,
        ContractCompatibilityProperties contractCompatibilityProperties,
        JdbcTemplate jdbcTemplate
    ) {
        this.handlerMapping = Objects.requireNonNull(handlerMapping, "handlerMapping must not be null");
        this.state = Objects.requireNonNull(state, "state must not be null");
        this.contractCompatibilityProperties = Objects.requireNonNull(
            contractCompatibilityProperties,
            "contractCompatibilityProperties must not be null"
        );
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    @After
    public void releaseEngagedKillSwitch() {
        if (engagedKillSwitchAgent != null) {
            String agentId = engagedKillSwitchAgent;
            engagedKillSwitchAgent = null;
            state.post(
                "/api/v1/msf/agents/" + agentId + "/kill-switch/release",
                "sharia-auditor-01",
                "SHARIA_AUDITOR",
                state.scopedKey("ks-rel-" + agentId),
                "{\"reason\":\"Scenario cleanup\"}"
            );
        }
    }

    @When("repository {string} is verified against contract {string}")
    public void repositoryIsVerifiedAgainstContract(String repository, String contractRelativePath) throws Exception {
        assertEquals("MasruFi_Framework", repository);
        Path contractPath = Path.of(contractRelativePath);
        assertTrue(Files.exists(contractPath), "Missing OpenAPI contract: " + contractPath);

        JsonNode openApi = yamlMapper.readTree(Files.readString(contractPath));
        assertEquals("3.1.0", openApi.path("openapi").asText());
        assertEquals("https://json-schema.org/draft/2020-12/schema", openApi.path("jsonSchemaDialect").asText());

        JsonNode schemas = openApi.path("components").path("schemas");
        assertFalse(schemas.isMissingNode(), "OpenAPI contract must define components.schemas");

        Set<String> docOps = new LinkedHashSet<>();
        List<String> unresolvedRefs = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> paths = openApi.path("paths").fields();
        while (paths.hasNext()) {
            Map.Entry<String, JsonNode> pathEntry = paths.next();
            String uriPath = pathEntry.getKey();
            Iterator<Map.Entry<String, JsonNode>> methods = pathEntry.getValue().fields();
            while (methods.hasNext()) {
                Map.Entry<String, JsonNode> opEntry = methods.next();
                String method = opEntry.getKey().toUpperCase();
                if (HTTP_METHODS.contains(method)) {
                    docOps.add(method + " " + uriPath);
                    collectUnresolvedSchemaRefs(opEntry.getValue(), schemas, unresolvedRefs);
                }
            }
        }

        Set<String> springOps = new LinkedHashSet<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            Set<String> patterns = entry.getKey().getPatternValues();
            Set<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods();
            for (String pattern : patterns) {
                if (!pattern.startsWith("/api/v1/msf")) {
                    continue;
                }
                for (RequestMethod method : methods) {
                    springOps.add(method.name() + " " + pattern);
                }
            }
        }

        this.documentedOperations = Set.copyOf(docOps);
        this.exposedOperations = Set.copyOf(springOps);
        this.missingSchemaRefs = List.copyOf(unresolvedRefs);
    }

    @Then("every documented operation conforms to the contract")
    public void everyDocumentedOperationConformsToTheContract() {
        assertFalse(documentedOperations.isEmpty(), "No documented operations found in OpenAPI contract");
        assertTrue(missingSchemaRefs.isEmpty(), "Unresolved OpenAPI schema refs: " + missingSchemaRefs);
        List<String> missingInController = documentedOperations.stream()
            .filter(op -> !exposedOperations.contains(op))
            .toList();
        assertTrue(missingInController.isEmpty(), "Documented OpenAPI operations missing in controller: " + missingInController);
    }

    @Then("no undocumented operation is exposed")
    public void noUndocumentedOperationIsExposed() {
        List<String> undocumented = exposedOperations.stream()
            .filter(op -> !documentedOperations.contains(op))
            .toList();
        assertTrue(undocumented.isEmpty(), "Undocumented /api/v1/msf operations exposed: " + undocumented);
    }

    @When("the markup of case {string} is changed to {money}")
    public void markupOfCaseIsChanged(String caseRef, MoneyAmount markup) {
        String caseId = state.resolveCaseId(caseRef);
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        long newMarkupMinor = MurabahaCaseBuilder.toMinor(markup.amount());
        String body = "{\"mandateId\":\"" + mandateId + "\",\"newMarkupMinor\":" + newMarkupMinor + "}";
        state.patch(
            "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("markup-" + caseRef + "-" + newMarkupMinor),
            body
        );
    }

    @Given("the request for case {string} has passed Sharia screening without recorded asset ownership")
    public void requestPassedScreeningWithoutOwnership(String caseRef) {
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String agentId = state.getLastAgentId();
        String createBody = MurabahaCaseBuilder.aMurabahaCase()
            .mandateId(mandateId)
            .asset("car")
            .cost("100000.00", "AED")
            .markupMinor(800_000L)
            .installments(24)
            .shariaRuleVersion(state.getActiveRuleVersion())
            .buildCreateRequestJson();
        HttpResponse<String> reqResp = state.post(
            "/api/v1/msf/murabaha/requests",
            agentId,
            "MSF_AGENT",
            state.scopedKey("own-req-" + caseRef),
            createBody
        );
        assertEquals(201, reqResp.statusCode(), reqResp.body());
        String caseId = state.getLastResponseJson().path("caseId").asText();
        state.getCaseAliases().put(caseRef, caseId);
        state.setCurrentCaseId(caseId);

        String screenBody = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildScreenRequestJson();
        HttpResponse<String> screenResp = state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/screen",
            agentId,
            "MSF_AGENT",
            state.scopedKey("own-scr-" + caseRef),
            screenBody
        );
        assertEquals(200, screenResp.statusCode(), screenResp.body());
        assertEquals("SHARIA_APPROVED", state.getLastResponseJson().path("status").asText());
    }

    @When("the murabaha contract is prepared for case {string}")
    public void murabahaContractPreparedForCase(String caseRef) {
        String caseId = state.resolveCaseId(caseRef);
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String body = "{\"mandateId\":\"" + mandateId + "\"}";
        state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/contract",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("own-ctr-" + caseRef),
            body
        );
    }

    @Then("the screening decision records rule catalogue version {string}")
    public void screeningDecisionRecordsCatalogueVersion(String version) throws Exception {
        String expectedRuleVersion = version.startsWith("SB-MUR-") ? version : "SB-MUR-" + version;
        String caseId = state.getCurrentCaseId();
        assertFalse(caseId == null || caseId.isBlank(), "Expected active caseId for @adm-a screening verification");
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String agentId = state.getLastAgentId();

        String screenBody = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildScreenRequestJson();
        HttpResponse<String> screenResp = state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/screen",
            agentId,
            "MSF_AGENT",
            state.scopedKey("adm-a-scr-" + caseId),
            screenBody
        );
        assertEquals(200, screenResp.statusCode(), screenResp.body());
        assertEquals("SHARIA_APPROVED", state.getLastResponseJson().path("status").asText());
        assertEquals(expectedRuleVersion, state.getLastResponseJson().path("shariaRuleVersion").asText());

        String persistedRuleVersion = jdbcTemplate.queryForObject(
            "SELECT sharia_rule_version FROM msf_murabaha_cases WHERE case_id = ?",
            String.class,
            caseId
        );
        assertEquals(expectedRuleVersion, persistedRuleVersion, "Persisted case must retain evaluated Sharia rule version");

        List<String> auditMetadatas = jdbcTemplate.queryForList(
            "SELECT metadata_json FROM msf_security_audit_logs WHERE entity_id = ? AND event_type = ?",
            String.class,
            caseId,
            "SHARIA_SCREENING"
        );
        assertFalse(
            auditMetadatas.isEmpty(),
            "Expected persisted SHARIA_SCREENING audit row in msf_security_audit_logs for case " + caseId
        );
        boolean auditHasRuleVersion = false;
        for (String meta : auditMetadatas) {
            JsonNode metaNode = jsonMapper.readTree(meta);
            String recorded = metaNode.path("metadata").path("shariaRuleVersion").asText("");
            if (recorded.isBlank()) {
                recorded = metaNode.path("shariaRuleVersion").asText("");
            }
            if (expectedRuleVersion.equals(recorded)) {
                auditHasRuleVersion = true;
                break;
            }
        }
        assertTrue(auditHasRuleVersion, "Expected shariaRuleVersion=" + expectedRuleVersion + " in audit log metadata");

        List<MsfScenarioState.CapturedKafkaEvent> events = state.pollKafkaEventsForCase(
            caseId,
            matched -> matched.stream().anyMatch(e -> "evt.msf.murabaha.sharia-screened.v1".equals(e.ceType()))
                && matched.stream().anyMatch(e -> "evt.msf.murabaha.audit.v1".equals(e.ceType())),
            Duration.ofSeconds(10)
        );
        boolean kafkaScreenedHasVersion = events.stream()
            .filter(e -> "evt.msf.murabaha.sharia-screened.v1".equals(e.ceType()))
            .anyMatch(e -> expectedRuleVersion.equals(jsonReadText(e.payloadJson(), "shariaRuleVersion")));
        assertTrue(kafkaScreenedHasVersion, "Expected evt.msf.murabaha.sharia-screened.v1 with " + expectedRuleVersion);

        boolean kafkaAuditHasVersion = events.stream()
            .filter(e -> "evt.msf.murabaha.audit.v1".equals(e.ceType()))
            .anyMatch(e -> "SHARIA_SCREENING".equals(jsonReadText(e.payloadJson(), "decisionStage"))
                && expectedRuleVersion.equals(jsonReadText(e.payloadJson(), "shariaRuleVersion")));
        assertTrue(kafkaAuditHasVersion, "Expected evt.msf.murabaha.audit.v1 SHARIA_SCREENING with " + expectedRuleVersion);
    }

    private String jsonReadText(String json, String field) {
        try {
            return jsonMapper.readTree(json).path(field).asText();
        } catch (Exception ex) {
            return "";
        }
    }

    @Then("every emitted event carries the CloudEvents attributes {string}")
    public void everyEmittedEventCarriesCloudEventsAttributes(String attributes) {
        List<String> requiredAttributes = Arrays.stream(attributes.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
        assertFalse(requiredAttributes.isEmpty(), "Expected at least one CloudEvents attribute to verify");

        String caseId = state.getCurrentCaseId();
        assertFalse(caseId == null || caseId.isBlank(), "Expected an active caseId for CloudEvents verification");
        String expectedMandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        assertFalse(
            expectedMandateId == null || expectedMandateId.isBlank(),
            "Expected an active mandateId for CloudEvents verification"
        );

        List<MsfScenarioState.CapturedKafkaEvent> kafkaEvents = state.pollKafkaEventsForCase(
            caseId,
            matched -> matched.stream().anyMatch(e -> "evt.msf.murabaha.requested.v1".equals(e.ceType()))
                && matched.stream().anyMatch(e -> "evt.msf.murabaha.audit.v1".equals(e.ceType())),
            Duration.ofSeconds(5)
        );
        assertFalse(kafkaEvents.isEmpty(), "Expected Kafka CloudEvents for case " + caseId);

        Map<String, MsfScenarioState.CapturedKafkaEvent> kafkaByCeId = new LinkedHashMap<>();
        for (MsfScenarioState.CapturedKafkaEvent event : kafkaEvents) {
            MsfScenarioState.assertCloudEventsHeaders(event, expectedMandateId);
            Instant.parse(event.ceTime());
            for (String attr : requiredAttributes) {
                String value = kafkaCloudEventAttribute(event, attr);
                assertFalse(value.isBlank(), "Missing Kafka CloudEvents attribute " + attr + " on " + event.ceType());
                if ("traceparent".equals(attr)) {
                    assertTrue(
                        NON_ZERO_TRACEPARENT.matcher(value).matches(),
                        "Invalid Kafka traceparent header: " + value
                    );
                } else if ("mandateid".equals(attr)) {
                    assertEquals(expectedMandateId, value, "Mismatched Kafka mandateid header");
                }
            }
            kafkaByCeId.put(event.ceId(), event);
        }

        HttpResponse<String> outboxResp = state.get(
            "/api/v1/msf/murabaha/outbox?caseId=" + caseId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, outboxResp.statusCode(), outboxResp.body());
        JsonNode outboxEvents = state.getLastResponseJson().path("events");
        assertTrue(outboxEvents.isArray() && !outboxEvents.isEmpty(), "Expected DB outbox events for case " + caseId);
        assertEquals(
            kafkaEvents.size(),
            outboxEvents.size(),
            "DB outbox event count must match emitted Kafka event count for case " + caseId
        );

        for (JsonNode ev : outboxEvents) {
            String ceId = ev.path("ceId").asText();
            String ceType = ev.path("ceType").asText();
            String ceSpecVersion = ev.path("ceSpecVersion").asText();
            String ceSource = ev.path("ceSource").asText();
            String ceTime = ev.path("ceTime").asText();
            String traceparent = ev.path("traceparent").asText();
            String mandateId = ev.path("mandateId").asText();

            assertFalse(ceId.isBlank(), "Missing outbox ceId");
            assertFalse(ceType.isBlank(), "Missing outbox ceType");
            assertEquals("1.0", ceSpecVersion, "Unexpected outbox ceSpecVersion");
            assertEquals("urn:masrufi:msf:murabaha", ceSource, "Unexpected outbox ceSource");
            assertFalse(ceTime.isBlank(), "Missing outbox ceTime");
            Instant.parse(ceTime);
            assertTrue(NON_ZERO_TRACEPARENT.matcher(traceparent).matches(), "Invalid outbox traceparent: " + traceparent);
            assertEquals(expectedMandateId, mandateId, "Unexpected outbox mandateId");
            assertFalse(ev.path("confirmedAt").asText().isBlank(), "Missing outbox confirmedAt");

            for (String attr : requiredAttributes) {
                String value = outboxCloudEventAttribute(ev, attr);
                assertFalse(value.isBlank(), "Missing outbox CloudEvents attribute " + attr + " on " + ceType);
            }

            MsfScenarioState.CapturedKafkaEvent kafkaMatch = kafkaByCeId.get(ceId);
            assertTrue(kafkaMatch != null, "DB outbox event ceId=" + ceId + " missing in Kafka stream");
            assertEquals(kafkaMatch.ceType(), ceType);
            assertEquals(kafkaMatch.ceSpecVersion(), ceSpecVersion);
            assertEquals(kafkaMatch.ceSource(), ceSource);
            assertEquals(kafkaMatch.traceparent(), traceparent);
            assertEquals(kafkaMatch.mandateId(), mandateId);
        }
    }

    private static String kafkaCloudEventAttribute(MsfScenarioState.CapturedKafkaEvent event, String attr) {
        return switch (attr) {
            case "ce_id" -> event.ceId();
            case "ce_type" -> event.ceType();
            case "ce_specversion" -> event.ceSpecVersion();
            case "ce_source" -> event.ceSource();
            case "ce_time" -> event.ceTime();
            case "traceparent" -> event.traceparent();
            case "mandateid" -> event.mandateId();
            default -> throw new AssertionError("Unsupported CloudEvents attribute: " + attr);
        };
    }

    private static String outboxCloudEventAttribute(JsonNode ev, String attr) {
        return switch (attr) {
            case "ce_id" -> ev.path("ceId").asText();
            case "ce_type" -> ev.path("ceType").asText();
            case "ce_specversion" -> ev.path("ceSpecVersion").asText();
            case "ce_source" -> ev.path("ceSource").asText();
            case "ce_time" -> ev.path("ceTime").asText();
            case "traceparent" -> ev.path("traceparent").asText();
            case "mandateid" -> ev.path("mandateId").asText();
            default -> throw new AssertionError("Unsupported CloudEvents attribute: " + attr);
        };
    }

    @Then("the trace of the journey carries the attributes {string}")
    public void traceCarriesAttributes(String attributes) throws Exception {
        List<String> expectedAttributes = Arrays.stream(attributes.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
        assertFalse(expectedAttributes.isEmpty(), "Expected trace attributes to verify");

        String caseId = state.getCurrentCaseId();
        assertFalse(caseId == null || caseId.isBlank(), "Expected active caseId for @adm-d trace check");
        String expectedMandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String expectedAgentId = state.getLastAgentId();

        List<MsfScenarioState.CapturedKafkaEvent> events = state.pollKafkaEventsForCase(
            caseId,
            matched -> matched.stream().anyMatch(e -> "evt.msf.murabaha.requested.v1".equals(e.ceType())),
            Duration.ofSeconds(10)
        );
        assertFalse(events.isEmpty(), "Expected Kafka events for case " + caseId);
        String expectedTraceparent = events.get(0).traceparent();
        assertTrue(
            NON_ZERO_TRACEPARENT.matcher(expectedTraceparent).matches(),
            "Expected non-zero W3C traceparent on journey event, got: " + expectedTraceparent
        );

        List<Map<String, Object>> auditRows = jdbcTemplate.queryForList(
            "SELECT traceparent, actor_id, metadata_json FROM msf_security_audit_logs WHERE entity_id = ?",
            caseId
        );
        assertFalse(
            auditRows.isEmpty(),
            "Expected trace audit row in msf_security_audit_logs for case " + caseId
        );

        boolean matchedTraceAttributes = false;
        for (Map<String, Object> row : auditRows) {
            String traceparent = String.valueOf(row.get("traceparent"));
            if (!expectedTraceparent.equals(traceparent)) {
                continue;
            }
            JsonNode meta = jsonMapper.readTree(String.valueOf(row.get("metadata_json")));
            JsonNode traceAttrs = meta.path("metadata").path("traceAttributes");
            if (traceAttrs.isMissingNode() || traceAttrs.isNull()) {
                traceAttrs = meta.path("traceAttributes");
            }
            boolean allPresent = true;
            for (String attr : expectedAttributes) {
                String actual = traceAttrs.path(attr).asText("");
                if ("agent.id".equals(attr) && !expectedAgentId.equals(actual)) {
                    allPresent = false;
                } else if ("mandate.id".equals(attr) && !expectedMandateId.equals(actual)) {
                    allPresent = false;
                } else if (actual.isBlank()) {
                    allPresent = false;
                }
            }
            if (allPresent) {
                matchedTraceAttributes = true;
                break;
            }
        }
        assertTrue(
            matchedTraceAttributes,
            "Expected journey trace record linked to traceparent=" + expectedTraceparent
                + " with attributes " + expectedAttributes
        );
    }

    @Then("no secret value appears in logs, events or responses")
    public void noSecretValueAppearsInLogsEventsOrResponses() throws Exception {
        String caseId = state.getCurrentCaseId();
        assertFalse(caseId == null || caseId.isBlank(), "Expected active caseId for secret-leak verification");

        HttpResponse<String> caseResp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, caseResp.statusCode(), caseResp.body());
        assertNoSecretLeak("case-response", caseResp.body());

        String dummyJwt = "eyJhbGciOiJFUzI1NiJ9.c2VjcmV0LXBheWxvYWQ.dummySignatureValue";
        HttpRequest probeRequest = HttpRequest.newBuilder(
            URI.create(state.baseUrl() + "/api/v1/msf/murabaha/requests/" + caseId)
        )
            .header("Authorization", "Bearer " + dummyJwt)
            .header("DPoP", dummyJwt)
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
            .GET()
            .build();
        HttpResponse<String> probeResp = HttpClient.newHttpClient().send(probeRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(401, probeResp.statusCode(), probeResp.body());
        assertFalse(
            probeResp.body().contains(dummyJwt),
            "Unauthorized response must never echo Bearer/DPoP JWT secret"
        );
        assertNoSecretLeak("unauth-response", probeResp.body());

        for (MsfScenarioState.CapturedKafkaEvent ev : state.eventsForCase(caseId)) {
            assertNoSecretLeak("kafka-" + ev.ceType(), ev.payloadJson());
        }

        List<Map<String, Object>> auditRows = jdbcTemplate.queryForList(
            "SELECT detail_summary, metadata_json FROM msf_security_audit_logs WHERE entity_id = ?",
            caseId
        );
        assertFalse(auditRows.isEmpty(), "Expected security audit rows to inspect for redacted secrets");
        for (Map<String, Object> row : auditRows) {
            assertNoSecretLeak("audit-detail", String.valueOf(row.get("detail_summary")));
            assertNoSecretLeak("audit-metadata", String.valueOf(row.get("metadata_json")));
        }
    }

    private static void assertNoSecretLeak(String location, String payload) {
        assertFalse(
            payload != null && RAW_SECRET_LEAK_PATTERN.matcher(payload).find(),
            "Secret token/key pattern leaked in " + location
        );
    }

    @When("the events emitted in the journey are validated against event contract {string} of repository {string}")
    public void eventsValidatedAgainstEventContract(String contract, String repo) throws Exception {
        assertEquals("MasruFi_Framework", repo);
        Path contractPath = Path.of(contract);
        assertTrue(Files.exists(contractPath), "Missing AsyncAPI contract: " + contractPath);

        String caseId = state.getCurrentCaseId();
        assertFalse(caseId == null || caseId.isBlank(), "Expected active caseId for AsyncAPI validation");

        List<MsfScenarioState.CapturedKafkaEvent> kafkaEvents = state.pollKafkaEventsForCase(
            caseId,
            matched -> matched.stream().anyMatch(e -> "evt.msf.murabaha.requested.v1".equals(e.ceType()))
                && matched.stream().anyMatch(e -> "evt.msf.murabaha.audit.v1".equals(e.ceType())),
            Duration.ofSeconds(10)
        );
        assertFalse(kafkaEvents.isEmpty(), "Expected emitted Kafka events for case " + caseId);

        List<MurabahaContractCompatibilityValidator.EventEnvelope> envelopes = new ArrayList<>();
        for (MsfScenarioState.CapturedKafkaEvent ev : kafkaEvents) {
            envelopes.add(new MurabahaContractCompatibilityValidator.EventEnvelope(
                ev.topic(),
                ev.ceId(),
                ev.ceType(),
                ev.ceSpecVersion(),
                ev.ceSource(),
                ev.ceTime(),
                ev.traceparent(),
                ev.mandateId(),
                ev.payloadJson()
            ));
        }

        HttpResponse<String> outboxResp = state.get(
            "/api/v1/msf/murabaha/outbox?caseId=" + caseId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, outboxResp.statusCode(), outboxResp.body());
        JsonNode outboxEvents = state.getLastResponseJson().path("events");
        assertTrue(outboxEvents.isArray() && !outboxEvents.isEmpty(), "Expected outbox events for case " + caseId);
        for (JsonNode ev : outboxEvents) {
            envelopes.add(new MurabahaContractCompatibilityValidator.EventEnvelope(
                ev.path("topic").asText(),
                ev.path("ceId").asText(),
                ev.path("ceType").asText(),
                ev.path("ceSpecVersion").asText(),
                ev.path("ceSource").asText(),
                ev.path("ceTime").asText(),
                ev.path("traceparent").asText(),
                ev.path("mandateId").asText(),
                ev.path("payloadJson").asText()
            ));
        }

        MurabahaContractCompatibilityValidator validator =
            new MurabahaContractCompatibilityValidator(contractCompatibilityProperties);
        this.asyncApiValidatedEventCount = envelopes.size();
        this.asyncApiValidationErrors = validator.validateAsyncApiEvents(contractPath, envelopes);
    }

    @Then("every emitted event conforms to its schema")
    public void everyEmittedEventConformsToItsSchema() {
        assertTrue(asyncApiValidatedEventCount > 0, "Expected at least one validated event");
        assertTrue(asyncApiValidationErrors.isEmpty(),
            "AsyncAPI event schema violations: " + asyncApiValidationErrors);
    }

    @Then("no call leaves the {string} product family")
    public void noCallLeavesProductFamily(String family) {
        assertEquals("MSF", family);
        HttpResponse<String> lastResponse = state.getLastResponse();
        assertTrue(lastResponse != null && lastResponse.statusCode() == 201,
            "Expected 201 Murabaha request response before checking boundary");
        assertEquals("MSF", lastResponse.headers().firstValue("X-Masrufi-Product-Family").orElse(null),
            "Murabaha endpoint must enforce and declare X-Masrufi-Product-Family=MSF");

        String caseId = state.getCurrentCaseId();
        assertTrue(caseId != null && !caseId.isBlank(), "Expected currentCaseId after request");

        List<MsfScenarioState.CapturedKafkaEvent> events = state.pollKafkaEventsForCase(
            caseId,
            list -> !list.isEmpty(),
            Duration.ofSeconds(10)
        );
        assertFalse(events.isEmpty(), "Expected family-local CloudEvents for case " + caseId);
        for (MsfScenarioState.CapturedKafkaEvent ev : events) {
            assertEquals("amanahfi.islamic.events", ev.topic(), "Unexpected cross-family Kafka topic: " + ev.topic());
            assertTrue(ev.ceType().startsWith("evt.msf."), "Unexpected cross-family CloudEvent type: " + ev.ceType());
            assertEquals("urn:masrufi:msf:murabaha", ev.ceSource(), "Unexpected cross-family ce_source: " + ev.ceSource());
        }

        List<String> foreignMappings = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            String beanPkg = entry.getValue().getBeanType().getPackageName();
            if (!beanPkg.contains(".murabaha")) {
                continue;
            }
            for (String pattern : entry.getKey().getPatternValues()) {
                if (!pattern.startsWith("/api/v1/msf")) {
                    foreignMappings.add(pattern);
                }
            }
        }
        assertTrue(foreignMappings.isEmpty(), "Murabaha mappings escaped /api/v1/msf: " + foreignMappings);
    }

    @Given("the kill switch for agent {string} is engaged")
    public void killSwitchForAgentIsEngaged(String agentRef) {
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/agents/" + agentRef + "/kill-switch/engage",
            "sharia-auditor-01",
            "SHARIA_AUDITOR",
            state.scopedKey("ks-eng-" + agentRef),
            "{\"reason\":\"ADM preliminary guardrail test\"}"
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertTrue(state.getLastResponseJson().path("engaged").asBoolean(), resp.body());
        this.engagedKillSwitchAgent = agentRef;
    }

    @Given("contract {string} of repository {string} at its last release is the compatibility baseline")
    public void contractAtLastReleaseIsBaseline(String contract, String repo) {
        assertEquals("MasruFi_Framework", repo);
        Path candidate = Path.of(contract);
        assertTrue(Files.exists(candidate), "Missing candidate OpenAPI contract: " + candidate);
        Path baseline = Path.of(contractCompatibilityProperties.getBaselinePath());
        assertTrue(Files.exists(baseline), "Missing baseline OpenAPI contract: " + baseline);
        this.openApiCandidatePath = candidate;
        this.openApiBaselinePath = baseline;
    }

    @When("the candidate contract on the main branch is compared with the baseline")
    public void candidateContractComparedWithBaseline() throws Exception {
        MurabahaContractCompatibilityValidator validator =
            new MurabahaContractCompatibilityValidator(contractCompatibilityProperties);
        this.openApiBreakingChanges = validator.findOpenApiBreakingChanges(
            openApiBaselinePath,
            openApiCandidatePath
        );
    }

    @Then("no breaking change is reported")
    public void noBreakingChangeIsReported() {
        assertTrue(openApiBreakingChanges.isEmpty(),
            "Breaking OpenAPI contract changes detected: " + openApiBreakingChanges);
    }

    private static void collectUnresolvedSchemaRefs(JsonNode node, JsonNode schemas, List<String> unresolved) {
        if (node == null || node.isMissingNode()) {
            return;
        }
        if (node.isObject()) {
            JsonNode ref = node.get("$ref");
            if (ref != null && ref.isTextual()) {
                String refText = ref.asText();
                String prefix = "#/components/schemas/";
                if (refText.startsWith(prefix)) {
                    String schemaName = refText.substring(prefix.length());
                    if (schemas.path(schemaName).isMissingNode()) {
                        unresolved.add(refText);
                    }
                }
            }
            node.fields().forEachRemaining(e -> collectUnresolvedSchemaRefs(e.getValue(), schemas, unresolved));
        } else if (node.isArray()) {
            node.forEach(item -> collectUnresolvedSchemaRefs(item, schemas, unresolved));
        }
    }
}
