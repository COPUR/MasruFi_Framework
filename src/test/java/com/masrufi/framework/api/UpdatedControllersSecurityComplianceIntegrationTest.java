package com.masrufi.framework.api;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.time.LocalDate;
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

@SpringBootTest
@AutoConfigureMockMvc
class UpdatedControllersSecurityComplianceIntegrationTest {

    private static final String TEST_KID = "sec-t41-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";
    private static final String BASE_HOST = "http://localhost";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair OFFICER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair BORROWER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair OTHER_BORROWER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair CUSTOMER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureFapi2Properties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json",
            UpdatedControllersSecurityComplianceIntegrationTest::issuerJwksJson);
    }

    @Test
    void allUpdatedControllersEnforceDpopSecurityHeadersAndEchoFapiIdOn401() throws Exception {
        String officerToken = buildSignedJwt("loan-officer-sec-01", List.of("LOAN_OFFICER"), OFFICER_DPOP_KEY);
        String agentToken = buildSignedJwt("msf-agent-sec-01", List.of("MSF_AGENT"), AGENT_DPOP_KEY);

        record Target(String path, String body, String token, KeyPair key, String idemHeader) {}
        List<Target> targets = List.of(
            new Target("/api/v1/loans", validLoanBody("borrower-sec-1"), officerToken, OFFICER_DPOP_KEY, "X-Idempotency-Key"),
            new Target("/api/v1/ai/analyze/loan-application", validAiBody("LOAN-AI-SEC-01"), officerToken, OFFICER_DPOP_KEY, "X-Idempotency-Key"),
            new Target("/api/v1/msf/mandates", validMandateBody("msf-agent-sec-01", "cust-sec-01"), agentToken, AGENT_DPOP_KEY, "Idempotency-Key")
        );

        for (Target t : targets) {
            String htu = BASE_HOST + t.path();

            // (a) Missing Authorization -> 401 + security headers + echoed X-FAPI-Interaction-ID
            String fapiA = UUID.randomUUID().toString();
            mockMvc.perform(post(t.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("DPoP", buildDpopProof("POST", htu, t.token(), t.key()))
                    .header("X-FAPI-Interaction-ID", fapiA)
                    .header(t.idemHeader(), "idem-" + UUID.randomUUID())
                    .content(t.body()))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "DPoP"))
                .andExpect(header().string("X-FAPI-Interaction-ID", fapiA))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

            // (b) Missing DPoP proof -> 401 + echoed X-FAPI-Interaction-ID
            String fapiB = UUID.randomUUID().toString();
            mockMvc.perform(post(t.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + t.token())
                    .header("X-FAPI-Interaction-ID", fapiB)
                    .header(t.idemHeader(), "idem-" + UUID.randomUUID())
                    .content(t.body()))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "DPoP"))
                .andExpect(header().string("X-FAPI-Interaction-ID", fapiB))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

            // (c) Wrong htm/htu DPoP proof -> 401 + echoed X-FAPI-Interaction-ID
            String fapiC = UUID.randomUUID().toString();
            mockMvc.perform(post(t.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + t.token())
                    .header("DPoP", buildDpopProof("GET", htu + "/wrong", t.token(), t.key()))
                    .header("X-FAPI-Interaction-ID", fapiC)
                    .header(t.idemHeader(), "idem-" + UUID.randomUUID())
                    .content(t.body()))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-FAPI-Interaction-ID", fapiC))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

            // (d) Replayed jti -> first accepted/processed, replay rejected 401 with echoed X-FAPI-Interaction-ID
            String replayedProof = buildDpopProof("POST", htu, t.token(), t.key());
            mockMvc.perform(post(t.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + t.token())
                    .header("DPoP", replayedProof)
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header(t.idemHeader(), "idem-" + UUID.randomUUID())
                    .content(t.body()))
                .andExpect(status().is2xxSuccessful());

            String fapiReplay = UUID.randomUUID().toString();
            mockMvc.perform(post(t.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + t.token())
                    .header("DPoP", replayedProof)
                    .header("X-FAPI-Interaction-ID", fapiReplay)
                    .header(t.idemHeader(), "idem-" + UUID.randomUUID())
                    .content(t.body()))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-FAPI-Interaction-ID", fapiReplay))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
    }

    @Test
    void allUpdatedControllersRejectInvalidFapiHeadersWithoutReflectingUnsafeInput() throws Exception {
        String officerToken = buildSignedJwt("loan-officer-sec-02", List.of("LOAN_OFFICER"), OFFICER_DPOP_KEY);
        String agentToken = buildSignedJwt("msf-agent-sec-02", List.of("MSF_AGENT"), AGENT_DPOP_KEY);

        record Target(String path, String body, String token, KeyPair key, String idemHeader) {}
        List<Target> targets = List.of(
            new Target("/api/v1/loans", validLoanBody("borrower-sec-2"), officerToken, OFFICER_DPOP_KEY, "X-Idempotency-Key"),
            new Target("/api/v1/ai/analyze/loan-application", validAiBody("LOAN-AI-SEC-02"), officerToken, OFFICER_DPOP_KEY, "X-Idempotency-Key"),
            new Target("/api/v1/msf/mandates", validMandateBody("msf-agent-sec-02", "cust-sec-02"), agentToken, AGENT_DPOP_KEY, "Idempotency-Key")
        );

        for (Target t : targets) {
            String htu = BASE_HOST + t.path();

            // Non-UUID X-FAPI-Interaction-ID -> 400 invalid_fapi_interaction_id AND never reflected in response header
            MvcResult nonUuidRes = mockMvc.perform(post(t.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + t.token())
                    .header("DPoP", buildDpopProof("POST", htu, t.token(), t.key()))
                    .header("X-FAPI-Interaction-ID", "not-a-uuid-unsafe")
                    .header(t.idemHeader(), "idem-" + UUID.randomUUID())
                    .content(t.body()))
                .andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("X-FAPI-Interaction-ID"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
            assertTrue(nonUuidRes.getResponse().getContentAsString().contains("invalid_fapi_interaction_id"));

            // Blank X-FAPI-Auth-Date with valid UUID -> 400 invalid_fapi_auth_date AND valid UUID echoed
            String fapiAuthDate = UUID.randomUUID().toString();
            MvcResult badAuthDate = mockMvc.perform(post(t.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + t.token())
                    .header("DPoP", buildDpopProof("POST", htu, t.token(), t.key()))
                    .header("X-FAPI-Interaction-ID", fapiAuthDate)
                    .header("X-FAPI-Auth-Date", "   ")
                    .header(t.idemHeader(), "idem-" + UUID.randomUUID())
                    .content(t.body()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("X-FAPI-Interaction-ID", fapiAuthDate))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
            assertTrue(badAuthDate.getResponse().getContentAsString().contains("invalid_fapi_auth_date"));

            // Blank X-FAPI-Customer-IP-Address with valid UUID -> 400 invalid_fapi_customer_ip AND valid UUID echoed
            String fapiIp = UUID.randomUUID().toString();
            MvcResult badIp = mockMvc.perform(post(t.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + t.token())
                    .header("DPoP", buildDpopProof("POST", htu, t.token(), t.key()))
                    .header("X-FAPI-Interaction-ID", fapiIp)
                    .header("X-FAPI-Customer-IP-Address", "   ")
                    .header(t.idemHeader(), "idem-" + UUID.randomUUID())
                    .content(t.body()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("X-FAPI-Interaction-ID", fapiIp))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
            assertTrue(badIp.getResponse().getContentAsString().contains("invalid_fapi_customer_ip"));
        }
    }

    @Test
    void crossControllerRbacMatrixEnforcesLeastPrivilegeAcrossAllControllers() throws Exception {
        String officerToken = buildSignedJwt("loan-officer-sec-03", List.of("LOAN_OFFICER"), OFFICER_DPOP_KEY);
        String borrowerToken = buildSignedJwt("borrower-sec-03", List.of("BORROWER"), BORROWER_DPOP_KEY);
        String customerToken = buildSignedJwt("msf-cust-sec-03", List.of("MSF_CUSTOMER"), CUSTOMER_DPOP_KEY);
        String auditorToken = buildSignedJwt("auditor-sec-03", List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);

        record ForbiddenCase(String path, String body, String token, KeyPair key, String idemHeader) {}
        List<ForbiddenCase> matrix = List.of(
            new ForbiddenCase("/api/v1/loans", validLoanBody("borrower-sec-03"), customerToken, CUSTOMER_DPOP_KEY, "X-Idempotency-Key"),
            new ForbiddenCase("/api/v1/ai/analyze/loan-application", validAiBody("LOAN-AI-SEC-03"), customerToken, CUSTOMER_DPOP_KEY, "X-Idempotency-Key"),
            new ForbiddenCase("/api/v1/msf/mandates", validMandateBody("msf-cust-sec-03", "cust-sec-03"), customerToken, CUSTOMER_DPOP_KEY, "Idempotency-Key"),
            new ForbiddenCase("/api/v1/loans", validLoanBody("borrower-sec-03"), auditorToken, AUDITOR_DPOP_KEY, "X-Idempotency-Key"),
            new ForbiddenCase("/api/v1/ai/analyze/loan-application", validAiBody("LOAN-AI-SEC-03"), auditorToken, AUDITOR_DPOP_KEY, "X-Idempotency-Key"),
            new ForbiddenCase("/api/v1/msf/mandates", validMandateBody("auditor-sec-03", "cust-sec-03"), auditorToken, AUDITOR_DPOP_KEY, "Idempotency-Key"),
            new ForbiddenCase("/api/v1/loans", validLoanBody("borrower-sec-03"), borrowerToken, BORROWER_DPOP_KEY, "X-Idempotency-Key"),
            new ForbiddenCase("/api/v1/ai/analyze/loan-application", validAiBody("LOAN-AI-SEC-03"), borrowerToken, BORROWER_DPOP_KEY, "X-Idempotency-Key"),
            new ForbiddenCase("/api/v1/msf/mandates", validMandateBody("loan-officer-sec-03", "cust-sec-03"), officerToken, OFFICER_DPOP_KEY, "Idempotency-Key")
        );

        for (ForbiddenCase fc : matrix) {
            String fapiId = UUID.randomUUID().toString();
            String htu = BASE_HOST + fc.path();
            mockMvc.perform(post(fc.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + fc.token())
                    .header("DPoP", buildDpopProof("POST", htu, fc.token(), fc.key()))
                    .header("X-FAPI-Interaction-ID", fapiId)
                    .header(fc.idemHeader(), "idem-rbac-" + UUID.randomUUID())
                    .content(fc.body()))
                .andExpect(status().isForbidden())
                .andExpect(header().string("X-FAPI-Interaction-ID", fapiId))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }

        // SHARIA_AUDITOR retains read-only access to murabaha outbox
        String outboxFapiId = UUID.randomUUID().toString();
        String outboxPath = "/api/v1/msf/murabaha/outbox";
        mockMvc.perform(get(outboxPath)
                .header("Authorization", "DPoP " + auditorToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + outboxPath, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", outboxFapiId))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", outboxFapiId));
    }

    @Test
    void allMutatingControllersEnforceIdempotencyKeyReplayAndPayloadConflict() throws Exception {
        String officerToken = buildSignedJwt("loan-officer-sec-04", List.of("LOAN_OFFICER"), OFFICER_DPOP_KEY);
        String agentToken = buildSignedJwt("msf-agent-sec-04", List.of("MSF_AGENT"), AGENT_DPOP_KEY);

        record MutatingCase(
            String path,
            String body,
            String mutatedBody,
            String idField,
            int expectedStatus,
            String token,
            KeyPair key,
            String idemHeader
        ) {}
        List<MutatingCase> cases = List.of(
            new MutatingCase(
                "/api/v1/loans",
                validLoanBody("borrower-sec-04"),
                validLoanBody("borrower-sec-04-mutated"),
                "loanId",
                201,
                officerToken,
                OFFICER_DPOP_KEY,
                "X-Idempotency-Key"
            ),
            new MutatingCase(
                "/api/v1/ai/analyze/loan-application",
                validAiBody("LOAN-AI-SEC-04"),
                validAiBody("LOAN-AI-SEC-04-MUTATED"),
                "analysisId",
                200,
                officerToken,
                OFFICER_DPOP_KEY,
                "X-Idempotency-Key"
            ),
            new MutatingCase(
                "/api/v1/msf/mandates",
                validMandateBody("msf-agent-sec-04", "cust-sec-04"),
                validMandateBody("msf-agent-sec-04", "cust-sec-04-mutated"),
                "mandateId",
                201,
                agentToken,
                AGENT_DPOP_KEY,
                "Idempotency-Key"
            )
        );

        for (MutatingCase mc : cases) {
            String htu = BASE_HOST + mc.path();

            // 1. Missing idempotency header -> 400 Bad Request
            String fapiMissing = UUID.randomUUID().toString();
            mockMvc.perform(post(mc.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + mc.token())
                    .header("DPoP", buildDpopProof("POST", htu, mc.token(), mc.key()))
                    .header("X-FAPI-Interaction-ID", fapiMissing)
                    .content(mc.body()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("X-FAPI-Interaction-ID", fapiMissing))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

            // 2. First create/process succeeds
            String idemKey = "idem-t41-" + UUID.randomUUID();
            MvcResult firstRes = mockMvc.perform(post(mc.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + mc.token())
                    .header("DPoP", buildDpopProof("POST", htu, mc.token(), mc.key()))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header(mc.idemHeader(), idemKey)
                    .content(mc.body()))
                .andExpect(status().is(mc.expectedStatus()))
                .andReturn();
            String firstId = jsonMapper.readTree(firstRes.getResponse().getContentAsString()).path(mc.idField()).asText();
            assertFalse(firstId.isBlank(), "Expected non-blank " + mc.idField());

            // 3. Exact idempotent replay returns same status and same resource ID
            MvcResult replayRes = mockMvc.perform(post(mc.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + mc.token())
                    .header("DPoP", buildDpopProof("POST", htu, mc.token(), mc.key()))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header(mc.idemHeader(), idemKey)
                    .content(mc.body()))
                .andExpect(status().is(mc.expectedStatus()))
                .andReturn();
            String replayId = jsonMapper.readTree(replayRes.getResponse().getContentAsString()).path(mc.idField()).asText();
            assertEquals(firstId, replayId, "Idempotent replay must return identical " + mc.idField());

            // 4. Mutated payload with same idempotency key fails closed with 409 Conflict
            String fapiConflict = UUID.randomUUID().toString();
            MvcResult conflictRes = mockMvc.perform(post(mc.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "DPoP " + mc.token())
                    .header("DPoP", buildDpopProof("POST", htu, mc.token(), mc.key()))
                    .header("X-FAPI-Interaction-ID", fapiConflict)
                    .header(mc.idemHeader(), idemKey)
                    .content(mc.mutatedBody()))
                .andExpect(status().isConflict())
                .andExpect(header().string("X-FAPI-Interaction-ID", fapiConflict))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
            assertTrue(conflictRes.getResponse().getContentAsString().contains("idempotency_conflict"));
        }
    }

    @Test
    void crossControllerBolaIsolationBlocksUnauthorizedResourceAccess() throws Exception {
        String officerToken = buildSignedJwt("loan-officer-sec-05", List.of("LOAN_OFFICER"), OFFICER_DPOP_KEY);
        String borrowerToken = buildSignedJwt("borrower-owner-05", List.of("BORROWER"), BORROWER_DPOP_KEY);
        String otherBorrowerToken = buildSignedJwt("borrower-other-05", List.of("BORROWER"), OTHER_BORROWER_DPOP_KEY);
        String agentToken = buildSignedJwt("msf-agent-sec-05", List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String customerToken = buildSignedJwt("msf-cust-other-05", List.of("MSF_CUSTOMER"), CUSTOMER_DPOP_KEY);

        // Create Loan for borrower-owner-05
        String loanCreateKey = "loan-bola-" + UUID.randomUUID();
        MvcResult loanRes = mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + "/api/v1/loans", officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", loanCreateKey)
                .content(validLoanBody("borrower-owner-05")))
            .andExpect(status().isCreated())
            .andReturn();
        String loanId = jsonMapper.readTree(loanRes.getResponse().getContentAsString()).path("loanId").asText();

        // Create AI Analysis as loan-officer-sec-05
        MvcResult aiRes = mockMvc.perform(post("/api/v1/ai/analyze/loan-application")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + "/api/v1/ai/analyze/loan-application", officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "ai-bola-" + UUID.randomUUID())
                .content(validAiBody("LOAN-AI-BOLA-05")))
            .andExpect(status().isOk())
            .andReturn();
        String analysisId = jsonMapper.readTree(aiRes.getResponse().getContentAsString()).path("analysisId").asText();

        // Create Murabaha Mandate as msf-agent-sec-05
        MvcResult mandateRes = mockMvc.perform(post("/api/v1/msf/mandates")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + "/api/v1/msf/mandates", agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "mnd-bola-" + UUID.randomUUID())
                .content(validMandateBody("msf-agent-sec-05", "cust-sec-05")))
            .andExpect(status().isCreated())
            .andReturn();
        String mandateId = jsonMapper.readTree(mandateRes.getResponse().getContentAsString()).path("mandateId").asText();

        // Cross-actor Loan BOLA: other borrower blocked (403 loan read & history, 404 officer idempotency record)
        String loanPath = "/api/v1/loans/" + loanId;
        mockMvc.perform(get(loanPath)
                .header("Authorization", "DPoP " + otherBorrowerToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + loanPath, otherBorrowerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        String historyPath = loanPath + "/payments";
        mockMvc.perform(get(historyPath)
                .header("Authorization", "DPoP " + otherBorrowerToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + historyPath, otherBorrowerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        String officerIdemPath = "/api/v1/loans/idempotency/loan-create/" + loanCreateKey;
        mockMvc.perform(get(officerIdemPath)
                .header("Authorization", "DPoP " + otherBorrowerToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + officerIdemPath, otherBorrowerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isNotFound());

        // Cross-actor AI Analysis BOLA: borrower and customer blocked (403)
        String aiGetPath = "/api/v1/ai/analyses/" + analysisId;
        mockMvc.perform(get(aiGetPath)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + aiGetPath, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        mockMvc.perform(get(aiGetPath)
                .header("Authorization", "DPoP " + customerToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + aiGetPath, customerToken, CUSTOMER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        // Cross-actor Mandate read blocked for borrower (403)
        String mandateGetPath = "/api/v1/msf/mandates/" + mandateId;
        mockMvc.perform(get(mandateGetPath)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + mandateGetPath, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        // Authorized principals succeed 200 with echoed X-FAPI-Interaction-ID
        String fapiLoanOk = UUID.randomUUID().toString();
        mockMvc.perform(get(loanPath)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + loanPath, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiLoanOk))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiLoanOk));

        String fapiAiOk = UUID.randomUUID().toString();
        mockMvc.perform(get(aiGetPath)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + aiGetPath, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiAiOk))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiAiOk));

        String fapiMndOk = UUID.randomUUID().toString();
        mockMvc.perform(get(mandateGetPath)
                .header("Authorization", "DPoP " + agentToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + mandateGetPath, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiMndOk))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiMndOk));
    }

    private static String validLoanBody(String borrowerId) {
        return """
            {
              "lenderId": "lender-sec-1",
              "borrowerId": "%s",
              "asset": {
                "type": "EQUITY",
                "ticker": "HLAL",
                "quantity": 10.00
              },
              "principalAmount": 1200.00,
              "currency": "USD",
              "repaymentDate": "%s",
              "purpose": "Security compliance test"
            }
            """.formatted(borrowerId, LocalDate.now().plusMonths(6));
    }

    private static String validAiBody(String loanAppId) {
        return """
            {
              "loanApplicationId": "%s",
              "analysisType": "COMPREHENSIVE",
              "includeRiskAssessment": true,
              "includeFraudDetection": true,
              "includeComplianceCheck": true,
              "customerData": {
                "creditScore": 750,
                "annualIncome": 102000.00,
                "debtToIncomeRatio": 0.35,
                "employmentHistory": 24,
                "homeOwnership": "RENT"
              },
              "loanData": {
                "requestedAmount": 50000.00,
                "loanPurpose": "HOME_IMPROVEMENT",
                "loanTerm": 60,
                "interestRate": 5.25
              }
            }
            """.formatted(loanAppId);
    }

    private static String validMandateBody(String agentId, String customerId) {
        return """
            {
              "agentId": "%s",
              "customerId": "%s",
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
            """.formatted(agentId, customerId);
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            return kpg.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static KeyPair generateEcKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(new ECGenParameterSpec("secp256r1"));
            return kpg.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey rsa = (RSAPublicKey) ISSUER_KEY.getPublic();
            Map<String, Object> jwk = new LinkedHashMap<>();
            jwk.put("kty", "RSA");
            jwk.put("kid", TEST_KID);
            jwk.put("alg", "RS256");
            jwk.put("use", "sig");
            jwk.put("n", b64u(toUnsignedBytes(rsa.getModulus())));
            jwk.put("e", b64u(toUnsignedBytes(rsa.getPublicExponent())));
            return new ObjectMapper().writeValueAsString(Map.of("keys", List.of(jwk)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String buildSignedJwt(String subject, List<String> roles, KeyPair dpopKey) throws Exception {
        Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", TEST_KID);
        Instant now = Instant.now();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", ISSUER);
        claims.put("sub", subject);
        claims.put("aud", AUDIENCE);
        claims.put("exp", now.plusSeconds(300).getEpochSecond());
        claims.put("iat", now.getEpochSecond());
        claims.put("roles", roles);
        claims.put("cnf", Map.of("jkt", computeEcJwkThumbprint((ECPublicKey) dpopKey.getPublic())));

        String signingInput = b64u(jsonMapper.writeValueAsBytes(header))
            + "." + b64u(jsonMapper.writeValueAsBytes(claims));
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(ISSUER_KEY.getPrivate());
        sig.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + b64u(sig.sign());
    }

    private String buildDpopProof(String htm, String htu, String accessToken, KeyPair dpopKey) throws Exception {
        ECPublicKey ec = (ECPublicKey) dpopKey.getPublic();
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("x", b64u(toFixedBytes(ec.getW().getAffineX(), 32)));
        jwk.put("y", b64u(toFixedBytes(ec.getW().getAffineY(), 32)));

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("typ", "dpop+jwt");
        header.put("alg", "ES256");
        header.put("jwk", jwk);

        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("htm", htm);
        claims.put("htu", htu);
        claims.put("iat", Instant.now().getEpochSecond());
        claims.put("ath", Fapi2JwsVerifier.computeSha256Base64Url(accessToken.getBytes(StandardCharsets.US_ASCII)));

        String signingInput = b64u(jsonMapper.writeValueAsBytes(header))
            + "." + b64u(jsonMapper.writeValueAsBytes(claims));
        Signature sig = Signature.getInstance("SHA256withECDSAinP1363Format");
        sig.initSign(dpopKey.getPrivate());
        sig.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + b64u(sig.sign());
    }

    private static String computeEcJwkThumbprint(ECPublicKey pub) {
        String x = b64u(toFixedBytes(pub.getW().getAffineX(), 32));
        String y = b64u(toFixedBytes(pub.getW().getAffineY(), 32));
        String canonical = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" + x + "\",\"y\":\"" + y + "\"}";
        return Fapi2JwsVerifier.computeSha256Base64Url(canonical.getBytes(StandardCharsets.UTF_8));
    }

    private static String b64u(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] toUnsignedBytes(BigInteger value) {
        byte[] raw = value.toByteArray();
        return raw[0] == 0 ? Arrays.copyOfRange(raw, 1, raw.length) : raw;
    }

    private static byte[] toFixedBytes(BigInteger value, int length) {
        byte[] raw = toUnsignedBytes(value);
        if (raw.length == length) {
            return raw;
        }
        byte[] out = new byte[length];
        int copyLen = Math.min(raw.length, length);
        System.arraycopy(raw, raw.length - copyLen, out, length - copyLen, copyLen);
        return out;
    }
}
