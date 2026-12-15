package com.masrufi.framework.acceptance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.cucumber.spring.ScenarioScope;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.stereotype.Component;

/**
 * Scenario-scoped harness state: HTTP client, Kafka consumer, case/mandate aliases, and CloudEvents captures.
 */
@Component
@ScenarioScope
public class MsfScenarioState {

    private static final Pattern NON_ZERO_TRACEPARENT = Pattern.compile(
        "^00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$"
    );

    @LocalServerPort
    private int port;

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final Map<String, String> mandateAliases = new HashMap<>();
    private final Map<String, String> mandateAgents = new HashMap<>();
    private final Map<String, String> caseAliases = new HashMap<>();
    private final List<CapturedKafkaEvent> capturedEvents = new ArrayList<>();

    private KafkaConsumer<String, String> kafkaConsumer;
    private String scenarioRunId = UUID.randomUUID().toString().substring(0, 8);
    private String scenarioName = "";
    private String activeRuleVersion = "SB-MUR-2026.1";
    private String currentMandateAlias;
    private String currentCaseId;
    private String lastRequestPath;
    private String lastRequestBody;
    private String lastAgentId = "agent-1";
    private String lastRequestIdempotencyKey;
    private String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    private HttpResponse<String> lastResponse;
    private JsonNode lastResponseJson;

    public void reset(String scenarioName) {
        this.scenarioName = scenarioName == null ? "" : scenarioName;
        this.scenarioRunId = UUID.randomUUID().toString().substring(0, 8);
        this.mandateAliases.clear();
        this.mandateAgents.clear();
        this.caseAliases.clear();
        this.capturedEvents.clear();
        this.activeRuleVersion = "SB-MUR-2026.1";
        this.currentMandateAlias = null;
        this.currentCaseId = null;
        this.lastRequestPath = null;
        this.lastRequestBody = null;
        this.lastAgentId = "agent-1";
        this.lastRequestIdempotencyKey = null;
        this.lastResponse = null;
        this.lastResponseJson = null;
        if (this.kafkaConsumer != null) {
            this.kafkaConsumer.close();
        }
        this.kafkaConsumer = MsfTestcontainersEnvironment.newEventsConsumer();
    }

    public void close() {
        if (this.kafkaConsumer != null) {
            this.kafkaConsumer.close();
            this.kafkaConsumer = null;
        }
    }

    public String baseUrl() {
        return "http://localhost:" + port;
    }

    public HttpResponse<String> post(
        String path,
        String subject,
        String role,
        String idempotencyKey,
        String body
    ) {
        return mutateWithHeaders("POST", path, subject, role, "Idempotency-Key", idempotencyKey, body);
    }

    public HttpResponse<String> postWithXIdempotencyKey(
        String path,
        String subject,
        String role,
        String idempotencyKey,
        String body
    ) {
        return mutateWithHeaders("POST", path, subject, role, "X-Idempotency-Key", idempotencyKey, body);
    }

    public HttpResponse<String> patch(
        String path,
        String subject,
        String role,
        String idempotencyKey,
        String body
    ) {
        return mutateWithHeaders("PATCH", path, subject, role, "Idempotency-Key", idempotencyKey, body);
    }

    private HttpResponse<String> mutateWithHeaders(
        String method,
        String path,
        String subject,
        String role,
        String idempotencyHeaderName,
        String idempotencyKey,
        String body
    ) {
        KeyPair dpopKey = MurabahaCaseBuilder.dpopKeyForRole(role);
        String token = MurabahaCaseBuilder.buildSignedJwt(subject, role, dpopKey);
        String htu = baseUrl() + stripQuery(path);
        String dpop = MurabahaCaseBuilder.buildDpopProof(method, htu, token, dpopKey);
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl() + path))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
            .header(idempotencyHeaderName, idempotencyKey)
            .header("traceparent", traceparent)
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .build();
        try {
            HttpResponse<String> response = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            this.lastResponse = response;
            this.lastResponseJson = parseQuietly(response.body());
            return response;
        } catch (Exception ex) {
            throw new IllegalStateException("HTTP " + method + " failed for " + path, ex);
        }
    }

    public HttpResponse<String> get(String path, String subject, String role) {
        KeyPair dpopKey = MurabahaCaseBuilder.dpopKeyForRole(role);
        String token = MurabahaCaseBuilder.buildSignedJwt(subject, role, dpopKey);
        String htu = baseUrl() + stripQuery(path);
        String dpop = MurabahaCaseBuilder.buildDpopProof("GET", htu, token, dpopKey);
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl() + path))
            .timeout(Duration.ofSeconds(10))
            .header("Authorization", "Bearer " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
            .header("traceparent", traceparent)
            .GET()
            .build();
        try {
            HttpResponse<String> response = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            this.lastResponse = response;
            this.lastResponseJson = parseQuietly(response.body());
            return response;
        } catch (Exception ex) {
            throw new IllegalStateException("HTTP GET failed for " + path, ex);
        }
    }

    private static String stripQuery(String path) {
        int queryIdx = path.indexOf('?');
        return queryIdx >= 0 ? path.substring(0, queryIdx) : path;
    }

    public List<CapturedKafkaEvent> pollKafkaEventsForCase(
        String caseId,
        java.util.function.Predicate<List<CapturedKafkaEvent>> readyCondition,
        Duration timeout
    ) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            ConsumerRecords<String, String> records = kafkaConsumer.poll(Duration.ofMillis(150));
            for (ConsumerRecord<String, String> record : records) {
                capturedEvents.add(CapturedKafkaEvent.from(record));
            }
            List<CapturedKafkaEvent> matched = capturedEvents.stream()
                .filter(e -> caseId != null && caseId.equals(e.partitionKey()))
                .toList();
            if (readyCondition.test(matched) || System.nanoTime() >= deadline) {
                return matched;
            }
        }
    }

    public List<CapturedKafkaEvent> eventsForCase(String caseId) {
        if (caseId == null) {
            return List.of();
        }
        return pollKafkaEventsForCase(caseId, list -> false, Duration.ofMillis(400));
    }

    public List<CapturedKafkaEvent> eventsForMandate(String mandateId) {
        if (mandateId == null) {
            return List.of();
        }
        pollKafkaEventsForCase("__none__", list -> false, Duration.ofMillis(400));
        return capturedEvents.stream()
            .filter(e -> mandateId.equals(e.mandateId()))
            .toList();
    }

    public String scopedKey(String rawKey) {
        return scenarioRunId + "-" + rawKey;
    }

    public String getScenarioName() {
        return scenarioName;
    }

    public String getActiveRuleVersion() {
        return activeRuleVersion;
    }

    public void setActiveRuleVersion(String activeRuleVersion) {
        this.activeRuleVersion = activeRuleVersion;
    }

    public Map<String, String> getMandateAliases() {
        return mandateAliases;
    }

    public Map<String, String> getMandateAgents() {
        return mandateAgents;
    }

    public Map<String, String> getCaseAliases() {
        return caseAliases;
    }

    public String getCurrentMandateAlias() {
        return currentMandateAlias;
    }

    public void setCurrentMandateAlias(String currentMandateAlias) {
        this.currentMandateAlias = currentMandateAlias;
    }

    public String getCurrentCaseId() {
        return currentCaseId;
    }

    public void setCurrentCaseId(String currentCaseId) {
        this.currentCaseId = currentCaseId;
    }

    public String getLastRequestPath() {
        return lastRequestPath;
    }

    public void setLastRequestPath(String lastRequestPath) {
        this.lastRequestPath = lastRequestPath;
    }

    public String getLastRequestBody() {
        return lastRequestBody;
    }

    public void setLastRequestBody(String lastRequestBody) {
        this.lastRequestBody = lastRequestBody;
    }

    public String getLastAgentId() {
        return lastAgentId;
    }

    public void setLastAgentId(String lastAgentId) {
        this.lastAgentId = lastAgentId;
    }

    public String getLastRequestIdempotencyKey() {
        return lastRequestIdempotencyKey;
    }

    public void setLastRequestIdempotencyKey(String lastRequestIdempotencyKey) {
        this.lastRequestIdempotencyKey = lastRequestIdempotencyKey;
    }

    public HttpResponse<String> getLastResponse() {
        return lastResponse;
    }

    public JsonNode getLastResponseJson() {
        return lastResponseJson;
    }

    public String resolveMandateId(String aliasOrId) {
        return mandateAliases.getOrDefault(aliasOrId, aliasOrId);
    }

    public String resolveCaseId(String aliasOrId) {
        return caseAliases.getOrDefault(aliasOrId, aliasOrId);
    }

    public static void assertCloudEventsHeaders(CapturedKafkaEvent event, String expectedMandateId) {
        if (event.ceId().isBlank()) {
            throw new AssertionError("Missing ce_id header");
        }
        if (event.ceType().isBlank()) {
            throw new AssertionError("Missing ce_type header");
        }
        if (!"1.0".equals(event.ceSpecVersion())) {
            throw new AssertionError("Unexpected ce_specversion: " + event.ceSpecVersion());
        }
        if (!"urn:masrufi:msf:murabaha".equals(event.ceSource())) {
            throw new AssertionError("Unexpected ce_source: " + event.ceSource());
        }
        if (event.ceTime().isBlank()) {
            throw new AssertionError("Missing ce_time header");
        }
        if (!NON_ZERO_TRACEPARENT.matcher(event.traceparent()).matches()) {
            throw new AssertionError("Invalid traceparent header: " + event.traceparent());
        }
        if (expectedMandateId != null && !expectedMandateId.equals(event.mandateId())) {
            throw new AssertionError("Expected mandateid=" + expectedMandateId + " but got " + event.mandateId());
        }
    }

    private JsonNode parseQuietly(String body) {
        if (body == null || body.isBlank()) {
            return mapper.createObjectNode();
        }
        try {
            return mapper.readTree(body);
        } catch (Exception ex) {
            return mapper.createObjectNode();
        }
    }

    public record CapturedKafkaEvent(
        String topic,
        String partitionKey,
        String ceId,
        String ceType,
        String ceSpecVersion,
        String ceSource,
        String ceTime,
        String traceparent,
        String mandateId,
        String payloadJson
    ) {
        static CapturedKafkaEvent from(ConsumerRecord<String, String> record) {
            return new CapturedKafkaEvent(
                record.topic(),
                record.key(),
                header(record, "ce_id"),
                header(record, "ce_type"),
                header(record, "ce_specversion"),
                header(record, "ce_source"),
                header(record, "ce_time"),
                header(record, "traceparent"),
                header(record, "mandateid"),
                record.value()
            );
        }

        private static String header(ConsumerRecord<String, String> record, String key) {
            Header header = record.headers().lastHeader(key);
            return header == null ? "" : new String(header.value(), StandardCharsets.UTF_8);
        }
    }
}
