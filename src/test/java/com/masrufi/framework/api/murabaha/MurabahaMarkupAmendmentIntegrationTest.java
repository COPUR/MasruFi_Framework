package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaCaseRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaJourneyService;
import com.masrufi.framework.application.murabaha.MurabahaMarkupAmendmentPort;
import com.masrufi.framework.application.murabaha.MurabahaMarkupAmendmentProperties;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.MurabahaStateConflictException;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
import com.masrufi.framework.infrastructure.sharia.ResourceShariaRuleCatalog;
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
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MurabahaMarkupAmendmentIntegrationTest {

    private static final String TEST_KID = "price-lock-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";
    private static final KeyPair ISSUER_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair OTHER_AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair SIGNER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair CUSTOMER_DPOP_KEY = generateEcKeyPair();

    @LocalServerPort
    private int port;

    @Autowired
    private MurabahaMarkupAmendmentPort amendmentPort;

    @Autowired
    private MurabahaMarkupAmendmentProperties amendmentProperties;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", MurabahaMarkupAmendmentIntegrationTest::issuerJwksJson);
        registry.add("masrufi.murabaha.markup-amendment.enabled", () -> "true");
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @Test
    void allowsIdempotentPreSignatureMarkupAmendmentAndEnforcesPostSignatureImmutabilityWithIoBudget() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String agentId = "agent-pl-" + suffix;
        String otherAgentId = "agent-pl-other-" + suffix;
        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String otherAgentToken = buildSignedJwt(otherAgentId, List.of("MSF_AGENT"), OTHER_AGENT_DPOP_KEY);
        String signerToken = buildSignedJwt("human-signer-pl-" + suffix, List.of("HUMAN_SIGNER"), SIGNER_DPOP_KEY);
        String customerToken = buildSignedJwt("cust-pl-" + suffix, List.of("MSF_CUSTOMER"), CUSTOMER_DPOP_KEY);
        String auditorToken = buildSignedJwt("auditor-pl-" + suffix, List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);

        try (HttpClient client = HttpClient.newHttpClient()) {
            String mandateId = createMandate(client, agentId, "cust-pl-" + suffix, agentToken, AGENT_DPOP_KEY);
            String caseId = createCase(client, mandateId, "cust-pl-" + suffix, agentToken, AGENT_DPOP_KEY, 10_000_000L, 800_000L);

            // 1. Pre-signature REQUESTED amendment succeeds (200 OK), persists V7 audit row, and meets Layer 1 I/O budget
            Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            stats.clear();
            long startNs = System.nanoTime();
            String idemReq1 = "pl-req-1-" + suffix;
            String patchBody1 = "{\"markupMinor\":850000,\"currency\":\"AED\",\"reason\":\"Negotiated dealer rebate\"}";
            HttpResponse<String> amendReq = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, idemReq1, patchBody1
            );
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            assertEquals(200, amendReq.statusCode(), amendReq.body());
            JsonNode amended1 = jsonMapper.readTree(amendReq.body());
            assertEquals(850_000L, amended1.path("markupMinor").asLong());
            assertEquals(10_850_000L, amended1.path("totalSaleMinor").asLong());
            assertEquals("REQUESTED", amended1.path("status").asText());
            assertTrue(
                stats.getPrepareStatementCount() <= amendmentProperties.getIoBudget().getMaxDbQueries(),
                "Pre-signature PATCH SQL count " + stats.getPrepareStatementCount()
                    + " exceeded budget " + amendmentProperties.getIoBudget().getMaxDbQueries()
            );
            assertTrue(
                elapsedMs <= amendmentProperties.getIoBudget().getMaxLatencyMs(),
                "Pre-signature PATCH latency " + elapsedMs + "ms exceeded budget "
                    + amendmentProperties.getIoBudget().getMaxLatencyMs() + "ms"
            );

            // 2. Idempotent replay returns identical 200 OK without creating a second V7 row
            HttpResponse<String> replayResp = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, idemReq1, patchBody1
            );
            assertEquals(200, replayResp.statusCode(), replayResp.body());
            assertEquals(850_000L, jsonMapper.readTree(replayResp.body()).path("markupMinor").asLong());
            assertEquals(1, amendmentPort.findByCaseId(caseId).size());

            // 3. Idempotency conflict (same key, different payload) -> 409 idempotency_conflict
            HttpResponse<String> idemConflict = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, idemReq1,
                "{\"markupMinor\":860000,\"currency\":\"AED\",\"reason\":\"Different payload\"}"
            );
            assertEquals(409, idemConflict.statusCode(), idemConflict.body());
            assertEquals("idempotency_conflict", jsonMapper.readTree(idemConflict.body()).path("code").asText());

            // 4. Security: 401 on missing/wrong DPoP htm; 403 on wrong role and BOLA other agent; 404 unknown case; 400 currency mismatch
            HttpResponse<String> noAuth = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/msf/murabaha/requests/" + caseId + "/markup"))
                    .header("Content-Type", "application/json")
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header("Idempotency-Key", "pl-noauth-" + suffix)
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(patchBody1))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(401, noAuth.statusCode(), noAuth.body());

            HttpResponse<String> wrongHtm = sendDpopWithMethodMismatch(
                client, "PATCH", "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-htm-" + suffix, patchBody1
            );
            assertEquals(401, wrongHtm.statusCode(), wrongHtm.body());

            HttpResponse<String> signerForbidden = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                signerToken, SIGNER_DPOP_KEY, "pl-rb-sign-" + suffix, patchBody1
            );
            assertEquals(403, signerForbidden.statusCode(), signerForbidden.body());

            HttpResponse<String> auditorForbidden = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                auditorToken, AUDITOR_DPOP_KEY, "pl-rb-aud-" + suffix, patchBody1
            );
            assertEquals(403, auditorForbidden.statusCode(), auditorForbidden.body());

            HttpResponse<String> bolaForbidden = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                otherAgentToken, OTHER_AGENT_DPOP_KEY, "pl-bola-" + suffix, patchBody1
            );
            assertEquals(403, bolaForbidden.statusCode(), bolaForbidden.body());

            HttpResponse<String> notFound = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/mrb-does-not-exist/markup",
                agentToken, AGENT_DPOP_KEY, "pl-404-" + suffix, patchBody1
            );
            assertEquals(404, notFound.statusCode(), notFound.body());

            HttpResponse<String> wrongCurrency = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-ccy-" + suffix,
                "{\"markupMinor\":850000,\"currency\":\"USD\",\"reason\":\"Wrong currency\"}"
            );
            assertEquals(400, wrongCurrency.statusCode(), wrongCurrency.body());

            // 5. Screen -> SHARIA_APPROVED: amendment succeeds, excessive Sharia markup rejected 422
            HttpResponse<String> screenResp = sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/screen",
                agentToken, AGENT_DPOP_KEY, "pl-scr-" + suffix,
                "{\"mandateId\":\"" + mandateId + "\",\"supplierOwnershipVerified\":true,\"fixedNonCompoundingPrice\":true}"
            );
            assertEquals(200, screenResp.statusCode(), screenResp.body());

            HttpResponse<String> amendScreened = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-scr-amd-" + suffix,
                "{\"markupMinor\":900000,\"currency\":\"AED\",\"reason\":\"Post-screening adjustment\"}"
            );
            assertEquals(200, amendScreened.statusCode(), amendScreened.body());
            assertEquals(900_000L, jsonMapper.readTree(amendScreened.body()).path("markupMinor").asLong());
            assertEquals(10_900_000L, jsonMapper.readTree(amendScreened.body()).path("totalSaleMinor").asLong());

            HttpResponse<String> shariaExceeded = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-sharia-422-" + suffix,
                "{\"markupMinor\":3000000,\"currency\":\"AED\",\"reason\":\"Exceeds 2500 bps\"}"
            );
            assertEquals(422, shariaExceeded.statusCode(), shariaExceeded.body());
            assertEquals("sharia_compliance_rejected", jsonMapper.readTree(shariaExceeded.body()).path("code").asText());

            // 6. Prepare contract -> PENDING_HUMAN_SIGNATURE: pre-signature amendment succeeds
            HttpResponse<String> prepResp = sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/contract",
                agentToken, AGENT_DPOP_KEY, "pl-ctr-" + suffix,
                "{\"mandateId\":\"" + mandateId + "\",\"assetAcquisitionRef\":\"acq-pl-1\"}"
            );
            assertEquals(200, prepResp.statusCode(), prepResp.body());

            HttpResponse<String> amendPending = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-pend-amd-" + suffix,
                "{\"markupMinor\":800000,\"currency\":\"AED\",\"reason\":\"Final pre-sign markup\"}"
            );
            assertEquals(200, amendPending.statusCode(), amendPending.body());
            assertEquals(800_000L, jsonMapper.readTree(amendPending.body()).path("markupMinor").asLong());
            assertEquals(10_800_000L, jsonMapper.readTree(amendPending.body()).path("totalSaleMinor").asLong());
            assertEquals(3, amendmentPort.findByCaseId(caseId).size());

            // 7. Human signs -> CONTRACT_SIGNED: PATCH /markup rejects 409 price_locked_after_signature, emits DENIED audit, leaves price intact, meets I/O budget
            HttpResponse<String> signResp = sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/sign",
                signerToken, SIGNER_DPOP_KEY, "pl-sign-" + suffix,
                "{\"humanSignerId\":\"human-signer-pl-" + suffix + "\",\"signatureReference\":\"sig-pl-1\",\"approved\":true}"
            );
            assertEquals(200, signResp.statusCode(), signResp.body());

            stats.clear();
            long conflictStartNs = System.nanoTime();
            HttpResponse<String> signedConflict = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-signed-409-" + suffix,
                "{\"markupMinor\":950000,\"currency\":\"AED\",\"reason\":\"Post-signature mutation attempt\"}"
            );
            long conflictElapsedMs = (System.nanoTime() - conflictStartNs) / 1_000_000L;
            assertEquals(409, signedConflict.statusCode(), signedConflict.body());
            assertTrue(signedConflict.headers().firstValue("Content-Type").orElse("").contains("application/problem+json"));
            assertEquals("price_locked_after_signature", jsonMapper.readTree(signedConflict.body()).path("code").asText());
            assertTrue(
                stats.getPrepareStatementCount() <= 6,
                "Rejected post-signature PATCH used too many queries: " + stats.getPrepareStatementCount()
            );
            assertTrue(
                conflictElapsedMs <= amendmentProperties.getIoBudget().getMaxLatencyMs(),
                "Rejected post-signature PATCH latency " + conflictElapsedMs + "ms exceeded budget"
            );

            // Verify price is untouched and DENIED audit event was persisted in outbox
            HttpResponse<String> getAfterConflict = sendDpop(
                client, "GET", "/api/v1/msf/murabaha/requests/" + caseId,
                agentToken, AGENT_DPOP_KEY, null, null
            );
            assertEquals(200, getAfterConflict.statusCode());
            assertEquals(800_000L, jsonMapper.readTree(getAfterConflict.body()).path("markupMinor").asLong());
            assertEquals(10_800_000L, jsonMapper.readTree(getAfterConflict.body()).path("totalSaleMinor").asLong());

            HttpResponse<String> outboxResp = sendDpop(
                client, "GET", "/api/v1/msf/murabaha/outbox?caseId=" + caseId,
                auditorToken, AUDITOR_DPOP_KEY, null, null
            );
            assertEquals(200, outboxResp.statusCode());
            JsonNode outboxEvents = jsonMapper.readTree(outboxResp.body()).path("events");
            int amendedEvents = 0;
            int deniedAmendAudits = 0;
            for (JsonNode ev : outboxEvents) {
                String ceType = ev.path("ceType").asText();
                String payload = ev.path("payloadJson").asText();
                if ("evt.msf.murabaha.markup-amended.v1".equals(ceType)) {
                    amendedEvents++;
                }
                if ("evt.msf.murabaha.audit.v1".equals(ceType)
                    && payload.contains("\"decisionStage\":\"AMEND_MARKUP\"")
                    && payload.contains("\"outcome\":\"DENIED\"")) {
                    deniedAmendAudits++;
                }
            }
            assertEquals(3, amendedEvents, "Only the 3 pre-signature amendments should emit markup-amended events");
            assertTrue(deniedAmendAudits >= 2, "Expected DENIED AMEND_MARKUP audit events for Sharia & post-signature rejections");

            // 8. SCHEDULE_ACTIVE and SETTLED also reject with 409 price_locked_after_signature
            HttpResponse<String> schedResp = sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/schedule",
                agentToken, AGENT_DPOP_KEY, "pl-sch-" + suffix,
                "{\"mandateId\":\"" + mandateId + "\",\"firstDueDate\":\"2027-02-01\"}"
            );
            assertEquals(200, schedResp.statusCode(), schedResp.body());

            HttpResponse<String> activeConflict = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-active-409-" + suffix,
                "{\"markupMinor\":950000,\"currency\":\"AED\",\"reason\":\"Active schedule attempt\"}"
            );
            assertEquals(409, activeConflict.statusCode(), activeConflict.body());
            assertEquals("price_locked_after_signature", jsonMapper.readTree(activeConflict.body()).path("code").asText());

            HttpResponse<String> settleResp = sendDpop(
                client, "POST", "/api/v1/msf/murabaha/requests/" + caseId + "/settle",
                customerToken, CUSTOMER_DPOP_KEY, "pl-settle-" + suffix,
                "{\"ruleVersion\":\"SB-MUR-2026.1\"}"
            );
            assertEquals(200, settleResp.statusCode(), settleResp.body());

            HttpResponse<String> settledConflict = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-settled-409-" + suffix,
                "{\"markupMinor\":950000,\"currency\":\"AED\",\"reason\":\"Settled case attempt\"}"
            );
            assertEquals(409, settledConflict.statusCode(), settledConflict.body());
            assertEquals("price_locked_after_signature", jsonMapper.readTree(settledConflict.body()).path("code").asText());

            // 9. CANCELLED and HITL_REJECTED terminal states also reject with 409 price_locked_after_signature
            String hitlCaseId = createCase(client, mandateId, "cust-pl-" + suffix, agentToken, AGENT_DPOP_KEY, 1_000_000L, 50_000L);
            assertEquals(200, sendDpop(client, "POST", "/api/v1/msf/murabaha/requests/" + hitlCaseId + "/screen",
                agentToken, AGENT_DPOP_KEY, "pl-h-scr-" + suffix,
                "{\"mandateId\":\"" + mandateId + "\",\"supplierOwnershipVerified\":true,\"fixedNonCompoundingPrice\":true}").statusCode());
            assertEquals(200, sendDpop(client, "POST", "/api/v1/msf/murabaha/requests/" + hitlCaseId + "/contract",
                agentToken, AGENT_DPOP_KEY, "pl-h-ctr-" + suffix,
                "{\"mandateId\":\"" + mandateId + "\",\"assetAcquisitionRef\":\"acq-h-1\"}").statusCode());
            assertEquals(200, sendDpop(client, "POST", "/api/v1/msf/murabaha/requests/" + hitlCaseId + "/sign",
                signerToken, SIGNER_DPOP_KEY, "pl-h-sign-" + suffix,
                "{\"humanSignerId\":\"human-signer-pl-" + suffix + "\",\"signatureReference\":\"sig-h-rej\",\"approved\":false}").statusCode());

            HttpResponse<String> hitlConflict = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + hitlCaseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-hitl-409-" + suffix,
                "{\"markupMinor\":60000,\"currency\":\"AED\",\"reason\":\"HITL rejected attempt\"}"
            );
            assertEquals(409, hitlConflict.statusCode(), hitlConflict.body());
            assertEquals("price_locked_after_signature", jsonMapper.readTree(hitlConflict.body()).path("code").asText());

            String cancelCaseId = createCase(client, mandateId, "cust-pl-" + suffix, agentToken, AGENT_DPOP_KEY, 1_000_000L, 50_000L);
            assertEquals(200, sendDpop(client, "POST", "/api/v1/msf/mandates/" + mandateId + "/revoke",
                agentToken, AGENT_DPOP_KEY, "pl-rev-" + suffix,
                "{\"reason\":\"Cancel unsigned case\"}").statusCode());

            HttpResponse<String> cancelConflict = sendDpop(
                client, "PATCH", "/api/v1/msf/murabaha/requests/" + cancelCaseId + "/markup",
                agentToken, AGENT_DPOP_KEY, "pl-cancel-409-" + suffix,
                "{\"markupMinor\":60000,\"currency\":\"AED\",\"reason\":\"Cancelled case attempt\"}"
            );
            assertEquals(409, cancelConflict.statusCode(), cancelConflict.body());
            assertEquals("price_locked_after_signature", jsonMapper.readTree(cancelConflict.body()).path("code").asText());
        }
    }

    @Test
    void featureFlagDisabledFailsClosedAndPropertiesValidateBounds() {
        MurabahaMarkupAmendmentProperties props = new MurabahaMarkupAmendmentProperties();
        assertTrue(props.isEnabled());
        props.setEnabled(false);
        assertFalse(props.isEnabled());
        assertThrows(IllegalArgumentException.class, () -> props.setIoBudget(null));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxDbQueries(0));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxDbQueries(101));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxLatencyMs(5L));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxLatencyMs(20_000L));
        props.getIoBudget().setMaxDbQueries(10);
        props.getIoBudget().setMaxLatencyMs(400L);
        assertEquals(10, props.getIoBudget().getMaxDbQueries());
        assertEquals(400L, props.getIoBudget().getMaxLatencyMs());

        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        List<MurabahaOutboxEvent> emitted = new ArrayList<>();
        OutboxPublishPort outbox = new OutboxPublishPort() {
            @Override
            public PublishConfirmation publish(MurabahaOutboxEvent event) {
                emitted.add(event);
                return new PublishConfirmation(event.ceId(), Instant.now());
            }

            @Override
            public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
                return List.of();
            }

            @Override
            public List<MurabahaOutboxEvent> findAll() {
                return List.copyOf(emitted);
            }

            @Override
            public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
                return List.of();
            }
        };
        Map<String, IdempotencyRepositoryPort.DurableIdempotencyRecord> idem = new ConcurrentHashMap<>();
        IdempotencyRepositoryPort idemPort = new IdempotencyRepositoryPort() {
            @Override
            public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String key) {
                return Optional.ofNullable(idem.get(DurableIdempotencyRecord.buildRecordId(scope, key)));
            }

            @Override
            public DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord record) {
                idem.put(record.recordId(), record);
                return record;
            }

            @Override
            public void deleteAndFlush(String recordId) {
                idem.remove(recordId);
            }
        };
        Map<String, AgentMandate> mandates = new ConcurrentHashMap<>();
        AgentMandateRepositoryPort mandatePort = new AgentMandateRepositoryPort() {
            @Override
            public AgentMandate save(AgentMandate m) {
                mandates.put(m.getMandateId(), m);
                return m;
            }

            @Override
            public Optional<AgentMandate> findById(String id) {
                return Optional.ofNullable(mandates.get(id));
            }

            @Override
            public Optional<AgentMandate> findByIdForUpdate(String id) {
                return Optional.ofNullable(mandates.get(id));
            }

            @Override
            public List<String> findMandateIdsByAgentId(String a) {
                return List.of();
            }
        };
        Map<String, MurabahaFinancingCase> cases = new ConcurrentHashMap<>();
        MurabahaCaseRepositoryPort casePort = new MurabahaCaseRepositoryPort() {
            @Override
            public MurabahaFinancingCase save(MurabahaFinancingCase c) {
                cases.put(c.getCaseId(), c);
                return c;
            }

            @Override
            public Optional<MurabahaFinancingCase> findById(String id) {
                return Optional.ofNullable(cases.get(id));
            }

            @Override
            public Optional<MurabahaFinancingCase> findByIdForUpdate(String id) {
                return Optional.ofNullable(cases.get(id));
            }

            @Override
            public List<MurabahaFinancingCase> findByMandateIdForUpdate(String m) {
                return List.of();
            }
        };

        MurabahaJourneyService disabledService = new MurabahaJourneyService(
            new ResourceShariaRuleCatalog(mapper),
            mandatePort,
            casePort,
            outbox,
            idemPort,
            mapper,
            Clock.fixed(Instant.parse("2026-12-15T00:00:00Z"), ZoneOffset.UTC),
            null,
            new IdempotencyProperties(),
            null,
            null,
            props
        );
        String fapiId = UUID.randomUUID().toString();
        AgentMandate m = disabledService.createMandate(
            "ff-mnd", "agent-ff", "agent-ff", "cust-ff",
            Set.of("msf:murabaha:request"), 20_000_000L, 40_000_000L, "AED", Set.of("VEHICLE"),
            Instant.parse("2028-12-31T00:00:00Z")
        );
        MurabahaFinancingCase c = disabledService.requestFinancing(
            "ff-req", fapiId, null, "agent-ff", m.getMandateId(), "cust-ff",
            "VEHICLE", "EV", "sup-ff", 10_000_000L, 800_000L, "AED", 24, "SB-MUR-2026.1"
        );
        MurabahaStateConflictException ex = assertThrows(
            MurabahaStateConflictException.class,
            () -> disabledService.amendMarkup("ff-amd", fapiId, null, "agent-ff", c.getCaseId(), 900_000L, "AED", null)
        );
        assertEquals("markup_amendment_disabled", ex.getCode());
        assertEquals(800_000L, cases.get(c.getCaseId()).getMarkupMinor());
        assertTrue(emitted.stream().anyMatch(e -> "evt.msf.murabaha.audit.v1".equals(e.ceType())
            && e.payloadJson().contains("\"decisionStage\":\"AMEND_MARKUP\"")
            && e.payloadJson().contains("\"outcome\":\"DENIED\"")));
    }

    private String createMandate(
        HttpClient client,
        String agentId,
        String customerId,
        String token,
        KeyPair dpopKey
    ) throws Exception {
        String body = """
            {
              "agentId": "%s",
              "customerId": "%s",
              "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
              "maxFinancingMinor": 20000000,
              "dailyAggregateCapMinor": 50000000,
              "currency": "AED",
              "allowedAssetCategories": ["VEHICLE"],
              "expiresAt": "%s"
            }
            """.formatted(agentId, customerId, Instant.now().plusSeconds(3600).toString());
        HttpResponse<String> resp = sendDpop(
            client, "POST", "/api/v1/msf/mandates", token, dpopKey, "mnd-" + UUID.randomUUID(), body
        );
        assertEquals(201, resp.statusCode(), resp.body());
        return jsonMapper.readTree(resp.body()).path("mandateId").asText();
    }

    private String createCase(
        HttpClient client,
        String mandateId,
        String customerId,
        String token,
        KeyPair dpopKey,
        long costMinor,
        long markupMinor
    ) throws Exception {
        String body = """
            {
              "mandateId": "%s",
              "customerId": "%s",
              "assetCategory": "VEHICLE",
              "assetDescription": "Electric SUV",
              "supplierRef": "sup-pl-1",
              "costPriceMinor": %d,
              "proposedMarkupMinor": %d,
              "currency": "AED",
              "installmentCount": 12,
              "shariaRuleVersion": "SB-MUR-2026.1"
            }
            """.formatted(mandateId, customerId, costMinor, markupMinor);
        HttpResponse<String> resp = sendDpop(
            client, "POST", "/api/v1/msf/murabaha/requests", token, dpopKey, "req-" + UUID.randomUUID(), body
        );
        assertEquals(201, resp.statusCode(), resp.body());
        return jsonMapper.readTree(resp.body()).path("caseId").asText();
    }

    private HttpResponse<String> sendDpop(
        HttpClient client,
        String method,
        String path,
        String token,
        KeyPair dpopKey,
        String idempotencyKey,
        String body
    ) throws Exception {
        return sendDpopWithMethodMismatch(client, method, method, path, token, dpopKey, idempotencyKey, body);
    }

    private HttpResponse<String> sendDpopWithMethodMismatch(
        HttpClient client,
        String httpMethod,
        String dpopHtm,
        String path,
        String token,
        KeyPair dpopKey,
        String idempotencyKey,
        String body
    ) throws Exception {
        String url = "http://127.0.0.1:" + port + path;
        String htu = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "DPoP " + token)
            .header("DPoP", buildDpopProof(dpopKey, dpopHtm, htu, token))
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString());
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        if ("GET".equals(httpMethod)) {
            builder.GET();
        } else {
            builder.header("Content-Type", "application/json")
                .method(httpMethod, HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body));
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
