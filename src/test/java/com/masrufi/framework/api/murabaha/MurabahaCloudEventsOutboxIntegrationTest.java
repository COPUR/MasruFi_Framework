package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Integration tests for MSF-28: CloudEvents 1.0 envelope propagation (HTTP -> DB outbox -> Kafka headers),
 * malformed/omitted W3C traceparent handling, idempotent replay zero-duplicate guarantee, and Pageable-bounded
 * outbox queries within Layer 1 I/O budget.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MurabahaCloudEventsOutboxIntegrationTest {

    private static final String TEST_KID = "ce-outbox-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";
    private static final int CONFIGURED_QUERY_LIMIT = 3;
    private static final Pattern NON_ZERO_TRACEPARENT = Pattern.compile(
        "^00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$"
    );

    private static final KeyPair ISSUER_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();

    @LocalServerPort
    private int port;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @MockitoBean
    private KafkaTemplate<String, String> kafkaTemplate;

    @Value("${masrufi.outbox.io-budget.max-db-queries:10}")
    private int maxOutboxDbQueries;

    @Value("${masrufi.outbox.io-budget.max-latency-ms:500}")
    private long maxOutboxLatencyMs;

    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final List<ProducerRecord<String, String>> capturedKafkaRecords = new CopyOnWriteArrayList<>();

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", MurabahaCloudEventsOutboxIntegrationTest::issuerJwksJson);
        registry.add("masrufi.outbox.kafka.enabled", () -> "true");
        registry.add("masrufi.outbox.query-limit", () -> String.valueOf(CONFIGURED_QUERY_LIMIT));
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUpKafkaCapture() {
        capturedKafkaRecords.clear();
        SendResult<String, String> okResult = mock(SendResult.class);
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            ProducerRecord<String, String> record = invocation.getArgument(0);
            capturedKafkaRecords.add(record);
            return CompletableFuture.completedFuture(okResult);
        });
    }

    @Test
    void enforcesTraceparentValidationGeneratesAndPropagatesIdenticallyToOutboxAndKafkaAndDeduplicatesReplays()
        throws Exception {
        String agentId = "agent-ce-" + UUID.randomUUID().toString().substring(0, 8);
        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);

        try (HttpClient client = HttpClient.newHttpClient()) {
            String mandateBody = """
                {
                  "agentId": "%s",
                  "customerId": "cust-ce-1",
                  "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract"],
                  "maxFinancingMinor": 20000000,
                  "dailyAggregateCapMinor": 60000000,
                  "currency": "AED",
                  "allowedAssetCategories": ["VEHICLE"],
                  "expiresAt": "%s"
                }
                """.formatted(agentId, Instant.now().plusSeconds(3600).toString());
            HttpResponse<String> mndResp = sendDpop(
                client, "POST", "/api/v1/msf/mandates", agentToken, AGENT_DPOP_KEY,
                "mnd-" + agentId, null, mandateBody
            );
            assertEquals(201, mndResp.statusCode(), mndResp.body());
            String mandateId = jsonMapper.readTree(mndResp.body()).path("mandateId").asText();

            String reqBody = """
                {
                  "mandateId": "%s",
                  "customerId": "cust-ce-1",
                  "assetCategory": "VEHICLE",
                  "assetDescription": "Electric SUV",
                  "supplierRef": "sup-ce-1",
                  "costPriceMinor": 10000000,
                  "proposedMarkupMinor": 800000,
                  "currency": "AED",
                  "installmentCount": 24,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId);

            // 1. Malformed traceparent variants MUST return 400 Bad Request and emit zero events
            List<String> invalidTraceparents = List.of(
                "not-a-valid-traceparent",
                "00-00000000000000000000000000000000-00f067aa0ba902b7-01",
                "00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01",
                "01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                "00-4BF92F3577B34DA6A3CE929D0E0E4736-00F067AA0BA902B7-01"
            );
            int badIdx = 0;
            for (String malformed : invalidTraceparents) {
                HttpResponse<String> badResp = sendDpop(
                    client, "POST", "/api/v1/msf/murabaha/requests", agentToken, AGENT_DPOP_KEY,
                    "bad-tp-" + badIdx++ + "-" + agentId, malformed, reqBody
                );
                assertEquals(400, badResp.statusCode(), "Expected 400 for traceparent=" + malformed + ": " + badResp.body());
                assertTrue(badResp.headers().firstValue("Content-Type").orElse("").contains("application/problem+json"));
            }
            assertEquals(0, capturedKafkaRecords.size(), "Malformed traceparent requests must emit zero Kafka events");

            // 2. Omitted traceparent generates a valid non-zero W3C traceparent propagated identically to response, DB outbox, and Kafka
            String idemKey = "omit-tp-" + agentId;
            HttpResponse<String> createdResp = sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests", agentToken, AGENT_DPOP_KEY,
                idemKey, null, reqBody
            );
            assertEquals(201, createdResp.statusCode(), createdResp.body());
            String caseId = jsonMapper.readTree(createdResp.body()).path("caseId").asText();
            String generatedTraceparent = createdResp.headers().firstValue("traceparent").orElse("");
            assertTrue(
                NON_ZERO_TRACEPARENT.matcher(generatedTraceparent).matches(),
                "Expected valid generated non-zero W3C traceparent header, got: " + generatedTraceparent
            );

            List<ProducerRecord<String, String>> caseKafkaEvents = capturedKafkaRecords.stream()
                .filter(r -> caseId.equals(r.key()))
                .toList();
            assertEquals(2, caseKafkaEvents.size(), "Expected 2 Kafka events (requested + audit)");

            HttpResponse<String> outboxResp = sendDpop(
                client, "GET", "/api/v1/msf/murabaha/outbox?caseId=" + caseId, agentToken, AGENT_DPOP_KEY,
                null, null, null
            );
            assertEquals(200, outboxResp.statusCode(), outboxResp.body());
            JsonNode outboxEvents = jsonMapper.readTree(outboxResp.body()).path("events");
            assertEquals(2, outboxEvents.size(), "Expected 2 DB outbox events for case");

            Map<String, JsonNode> outboxByCeId = new LinkedHashMap<>();
            for (JsonNode ev : outboxEvents) {
                String ceId = ev.path("ceId").asText();
                assertFalse(ceId.isBlank(), "Outbox ceId must not be blank");
                assertFalse(ev.path("ceType").asText().isBlank(), "Outbox ceType must not be blank");
                assertEquals("1.0", ev.path("ceSpecVersion").asText());
                assertEquals("urn:masrufi:msf:murabaha", ev.path("ceSource").asText());
                assertNotNull(Instant.parse(ev.path("ceTime").asText()));
                assertEquals(generatedTraceparent, ev.path("traceparent").asText());
                assertEquals(mandateId, ev.path("mandateId").asText());
                assertFalse(ev.path("confirmedAt").asText().isBlank());
                outboxByCeId.put(ceId, ev);
            }

            for (ProducerRecord<String, String> record : caseKafkaEvents) {
                assertEquals("amanahfi.islamic.events", record.topic());
                String ceId = headerValue(record, "ce_id");
                String ceType = headerValue(record, "ce_type");
                String ceSpec = headerValue(record, "ce_specversion");
                String ceSource = headerValue(record, "ce_source");
                String ceTime = headerValue(record, "ce_time");
                String kafkaTraceparent = headerValue(record, "traceparent");
                String kafkaMandateId = headerValue(record, "mandateid");

                assertFalse(ceId.isBlank(), "Kafka ce_id missing");
                assertFalse(ceType.isBlank(), "Kafka ce_type missing");
                assertEquals("1.0", ceSpec);
                assertEquals("urn:masrufi:msf:murabaha", ceSource);
                assertNotNull(Instant.parse(ceTime));
                assertEquals(generatedTraceparent, kafkaTraceparent);
                assertEquals(mandateId, kafkaMandateId);

                JsonNode dbMatch = outboxByCeId.get(ceId);
                assertNotNull(dbMatch, "Kafka event ce_id=" + ceId + " not found in DB outbox");
                assertEquals(dbMatch.path("ceType").asText(), ceType);
                assertEquals(dbMatch.path("traceparent").asText(), kafkaTraceparent);
                assertEquals(dbMatch.path("mandateId").asText(), kafkaMandateId);
            }

            // 3. Idempotency-Key replay emits ZERO duplicate DB outbox or Kafka events
            HttpResponse<String> replayResp = sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests", agentToken, AGENT_DPOP_KEY,
                idemKey, null, reqBody
            );
            assertEquals(201, replayResp.statusCode(), replayResp.body());
            assertEquals(caseId, jsonMapper.readTree(replayResp.body()).path("caseId").asText());

            long kafkaCountAfterReplay = capturedKafkaRecords.stream().filter(r -> caseId.equals(r.key())).count();
            assertEquals(2L, kafkaCountAfterReplay, "Idempotency-Key replay must emit zero duplicate Kafka events");

            HttpResponse<String> outboxAfterReplay = sendDpop(
                client, "GET", "/api/v1/msf/murabaha/outbox?caseId=" + caseId, agentToken, AGENT_DPOP_KEY,
                null, null, null
            );
            assertEquals(200, outboxAfterReplay.statusCode(), outboxAfterReplay.body());
            assertEquals(
                2,
                jsonMapper.readTree(outboxAfterReplay.body()).path("events").size(),
                "Idempotency-Key replay must emit zero duplicate DB outbox events"
            );
        }
    }

    @Test
    void enforcesPageableQueryLimitAndLayer1IoBudgetAcrossCaseMandateAndAuditorOutboxQueries() throws Exception {
        String agentId = "agent-bound-" + UUID.randomUUID().toString().substring(0, 8);
        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String auditorToken = buildSignedJwt("sharia-auditor-bound", List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        try (HttpClient client = HttpClient.newHttpClient()) {
            String mandateBody = """
                {
                  "agentId": "%s",
                  "customerId": "cust-bound-1",
                  "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract"],
                  "maxFinancingMinor": 20000000,
                  "dailyAggregateCapMinor": 60000000,
                  "currency": "AED",
                  "allowedAssetCategories": ["VEHICLE"],
                  "expiresAt": "%s"
                }
                """.formatted(agentId, Instant.now().plusSeconds(3600).toString());
            HttpResponse<String> mndResp = sendDpop(
                client, "POST", "/api/v1/msf/mandates", agentToken, AGENT_DPOP_KEY,
                "mnd-" + agentId, traceparent, mandateBody
            );
            assertEquals(201, mndResp.statusCode(), mndResp.body());
            String mandateId = jsonMapper.readTree(mndResp.body()).path("mandateId").asText();

            // Drive request (2 events) + screen (2 events) + contract (2 events) = 6 outbox events > CONFIGURED_QUERY_LIMIT (3)
            String reqBody = """
                {
                  "mandateId": "%s",
                  "customerId": "cust-bound-1",
                  "assetCategory": "VEHICLE",
                  "assetDescription": "Cargo Van",
                  "supplierRef": "sup-bound-1",
                  "costPriceMinor": 10000000,
                  "proposedMarkupMinor": 800000,
                  "currency": "AED",
                  "installmentCount": 24,
                  "shariaRuleVersion": "SB-MUR-2026.1"
                }
                """.formatted(mandateId);
            HttpResponse<String> reqResp = sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests", agentToken, AGENT_DPOP_KEY,
                "req-bound-" + agentId, traceparent, reqBody
            );
            assertEquals(201, reqResp.statusCode(), reqResp.body());
            String caseId = jsonMapper.readTree(reqResp.body()).path("caseId").asText();

            assertEquals(200, sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/screen", agentToken, AGENT_DPOP_KEY,
                "scr-bound-" + agentId, traceparent,
                "{\"mandateId\":\"" + mandateId + "\",\"supplierOwnershipVerified\":true,\"fixedNonCompoundingPrice\":true}"
            ).statusCode());

            assertEquals(200, sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/contract", agentToken, AGENT_DPOP_KEY,
                "ctr-bound-" + agentId, traceparent,
                "{\"mandateId\":\"" + mandateId + "\",\"assetAcquisitionRef\":\"acq-bound-1\"}"
            ).statusCode());

            Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

            // 1. findByCaseId bounded by query-limit within Layer 1 I/O budget
            stats.clear();
            long startNs = System.nanoTime();
            HttpResponse<String> byCaseResp = sendDpop(
                client, "GET", "/api/v1/msf/murabaha/outbox?caseId=" + caseId, agentToken, AGENT_DPOP_KEY,
                null, traceparent, null
            );
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            assertEquals(200, byCaseResp.statusCode(), byCaseResp.body());
            JsonNode byCaseEvents = jsonMapper.readTree(byCaseResp.body()).path("events");
            assertEquals(CONFIGURED_QUERY_LIMIT, byCaseEvents.size(), "Case outbox query must be bounded to query-limit");
            assertDeterministicOrder(byCaseEvents);
            assertTrue(stats.getPrepareStatementCount() <= maxOutboxDbQueries,
                "findByCaseId DB queries exceeded budget: " + stats.getPrepareStatementCount());
            assertTrue(elapsedMs <= maxOutboxLatencyMs, "findByCaseId latency exceeded budget: " + elapsedMs + "ms");

            // 2. findByMandateIds (agent unscoped outbox) bounded by query-limit within Layer 1 I/O budget
            stats.clear();
            startNs = System.nanoTime();
            HttpResponse<String> byAgentResp = sendDpop(
                client, "GET", "/api/v1/msf/murabaha/outbox", agentToken, AGENT_DPOP_KEY,
                null, traceparent, null
            );
            elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            assertEquals(200, byAgentResp.statusCode(), byAgentResp.body());
            JsonNode byAgentEvents = jsonMapper.readTree(byAgentResp.body()).path("events");
            assertEquals(CONFIGURED_QUERY_LIMIT, byAgentEvents.size(),
                "Mandate-scoped outbox query must be bounded to query-limit");
            assertDeterministicOrder(byAgentEvents);
            assertTrue(stats.getPrepareStatementCount() <= maxOutboxDbQueries,
                "findByMandateIds DB queries exceeded budget: " + stats.getPrepareStatementCount());
            assertTrue(elapsedMs <= maxOutboxLatencyMs, "findByMandateIds latency exceeded budget: " + elapsedMs + "ms");

            // 3. findAll (SHARIA_AUDITOR unscoped outbox) bounded by query-limit within Layer 1 I/O budget
            stats.clear();
            startNs = System.nanoTime();
            HttpResponse<String> byAuditorResp = sendDpop(
                client, "GET", "/api/v1/msf/murabaha/outbox", auditorToken, AUDITOR_DPOP_KEY,
                null, traceparent, null
            );
            elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            assertEquals(200, byAuditorResp.statusCode(), byAuditorResp.body());
            JsonNode byAuditorEvents = jsonMapper.readTree(byAuditorResp.body()).path("events");
            assertEquals(CONFIGURED_QUERY_LIMIT, byAuditorEvents.size(),
                "Auditor outbox findAll query must be bounded to query-limit");
            assertDeterministicOrder(byAuditorEvents);
            assertTrue(stats.getPrepareStatementCount() <= maxOutboxDbQueries,
                "findAll DB queries exceeded budget: " + stats.getPrepareStatementCount());
            assertTrue(elapsedMs <= maxOutboxLatencyMs, "findAll latency exceeded budget: " + elapsedMs + "ms");
        }
    }

    private static void assertDeterministicOrder(JsonNode events) {
        Instant prevTime = null;
        String prevId = null;
        for (JsonNode ev : events) {
            Instant curTime = Instant.parse(ev.path("ceTime").asText());
            String curId = ev.path("ceId").asText();
            if (prevTime != null) {
                int cmp = prevTime.compareTo(curTime);
                assertTrue(cmp <= 0, "Expected ascending ceTime order");
                if (cmp == 0) {
                    assertTrue(prevId.compareTo(curId) <= 0, "Expected ascending ceId tie-breaker on equal ceTime");
                }
            }
            prevTime = curTime;
            prevId = curId;
        }
    }

    private static String headerValue(ProducerRecord<String, String> record, String key) {
        Header header = record.headers().lastHeader(key);
        return header == null ? "" : new String(header.value(), StandardCharsets.UTF_8);
    }

    private HttpResponse<String> sendDpop(
        HttpClient client,
        String method,
        String path,
        String token,
        KeyPair dpopKey,
        String idempotencyKey,
        String traceparent,
        String body
    ) throws Exception {
        String url = "http://127.0.0.1:" + port + path;
        String htu = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "DPoP " + token)
            .header("DPoP", buildDpopProof(dpopKey, method, htu, token))
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString());
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        if (traceparent != null) {
            builder.header("traceparent", traceparent);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body));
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
        String signingInput = b64Url(jsonMapper.writeValueAsBytes(header))
            + "." + b64Url(jsonMapper.writeValueAsBytes(claims));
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
        String signingInput = b64Url(jsonMapper.writeValueAsBytes(header))
            + "." + b64Url(jsonMapper.writeValueAsBytes(claims));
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
