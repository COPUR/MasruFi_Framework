package com.masrufi.framework.api.loan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.loan.LoanOrchestrationService;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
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
class LoanControllerIntegrationTest {

    private static final String TEST_KID = "loan-test-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair OFFICER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair BORROWER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair OTHER_BORROWER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OutboxPublishPort outboxPublisher;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureFapi2Properties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", LoanControllerIntegrationTest::issuerJwksJson);
    }

    @Test
    void enforcesDpopFapiHeadersRbacIdempotencyBolaAndCloudEventsAuditOnLoanEndpoints() throws Exception {
        String officerToken = buildSignedJwt("loan-officer-1", List.of("LOAN_OFFICER"), OFFICER_DPOP_KEY);
        String borrowerToken = buildSignedJwt("borrower-1", List.of("BORROWER"), BORROWER_DPOP_KEY);
        String otherBorrowerToken = buildSignedJwt("borrower-99", List.of("BORROWER"), OTHER_BORROWER_DPOP_KEY);
        String auditorToken = buildSignedJwt("sharia-auditor-1", List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);
        String msfAgentToken = buildSignedJwt("msf-agent-1", List.of("MSF_AGENT"), AGENT_DPOP_KEY);

        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String loansHtu = "http://localhost/api/v1/loans";
        LocalDate futureRepayment = LocalDate.now().plusMonths(6);

        String createBody = """
            {
              "lenderId": "lender-1",
              "borrowerId": "borrower-1",
              "asset": {
                "type": "EQUITY",
                "ticker": "HLAL",
                "quantity": 12.50
              },
              "principalAmount": 1500.00,
              "currency": "USD",
              "repaymentDate": "%s",
              "purpose": "Medical support"
            }
            """.formatted(futureRepayment);

        // 1. Missing Authorization -> 401 RFC 9457 Problem Details
        mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "loan-no-auth")
                .content(createBody))
            .andExpect(status().isUnauthorized());

        // 2. Missing DPoP proof header -> 401 invalid_dpop_proof
        MvcResult missingDpop = mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + officerToken)
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "loan-no-dpop")
                .content(createBody))
            .andExpect(status().isUnauthorized())
            .andReturn();
        assertTrue(missingDpop.getResponse().getContentAsString().contains("invalid_dpop_proof"));

        // 3. Invalid DPoP proof (mismatched EC key / jkt thumbprint) -> 401
        MvcResult wrongDpopKey = mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "loan-wrong-dpop")
                .content(createBody))
            .andExpect(status().isUnauthorized())
            .andReturn();
        assertTrue(wrongDpopKey.getResponse().getContentAsString().contains("invalid_dpop_proof"));

        // 4. Invalid X-FAPI-Interaction-ID -> 400 invalid_fapi_interaction_id
        MvcResult badFapiId = mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", "not-a-uuid")
                .header("X-Idempotency-Key", "loan-bad-fapi")
                .content(createBody))
            .andExpect(status().isBadRequest())
            .andReturn();
        assertTrue(badFapiId.getResponse().getContentAsString().contains("invalid_fapi_interaction_id"));

        // 5. Invalid optional X-FAPI-Customer-IP-Address (blank) -> 400
        mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "loan-bad-ip")
                .header("X-FAPI-Customer-IP-Address", "   ")
                .content(createBody))
            .andExpect(status().isBadRequest());

        // 6. Missing X-Idempotency-Key -> 400
        mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .content(createBody))
            .andExpect(status().isBadRequest());

        // 7. Unauthorized roles (SHARIA_AUDITOR and MSF_AGENT cannot create loans) -> 403
        mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + auditorToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "loan-auditor-forbidden")
                .content(createBody))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + msfAgentToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, msfAgentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "loan-agent-forbidden")
                .content(createBody))
            .andExpect(status().isForbidden());

        // 8. Valid FAPI 2.0 + DPoP loan creation -> 201 Created + correlation headers + outbox audit
        String fapiCreateId = UUID.randomUUID().toString();
        String createIdemKey = "loan-create-" + UUID.randomUUID();
        MvcResult createdResult = mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiCreateId)
                .header("X-Idempotency-Key", createIdemKey)
                .header("X-FAPI-Auth-Date", "Sat, 05 Dec 2026 12:00:00 GMT")
                .header("X-FAPI-Customer-IP-Address", "203.0.113.25")
                .header("traceparent", traceparent)
                .content(createBody))
            .andExpect(status().isCreated())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiCreateId))
            .andExpect(header().string("X-Idempotency-Key", createIdemKey))
            .andExpect(header().string("traceparent", traceparent))
            .andReturn();

        JsonNode createdJson = jsonMapper.readTree(createdResult.getResponse().getContentAsString());
        String loanId = createdJson.path("loanId").asText();
        assertFalse(loanId.isBlank());
        assertEquals("ACTIVE", createdJson.path("status").asText());
        assertTrue(createdResult.getResponse().getHeader("Location").endsWith("/api/v1/loans/" + loanId));

        List<MurabahaOutboxEvent> loanEvents = outboxPublisher.findByCaseId(loanId);
        assertEquals(2, loanEvents.size());
        MurabahaOutboxEvent auditEvent = loanEvents.stream()
            .filter(e -> LoanOrchestrationService.EVENT_LOAN_AUDIT.equals(e.ceType()))
            .findFirst()
            .orElseThrow();
        assertEquals(traceparent, auditEvent.traceparent());
        assertFalse(auditEvent.payloadJson().contains("203.0.113.25"));
        assertTrue(auditEvent.payloadJson().contains("\"customerIpPresent\":true"));

        // 9. Idempotent replay with same key & payload -> 201 with same loanId and zero extra outbox rows
        MvcResult replayCreate = mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", createIdemKey)
                .header("traceparent", traceparent)
                .content(createBody))
            .andExpect(status().isCreated())
            .andReturn();
        assertEquals(loanId, jsonMapper.readTree(replayCreate.getResponse().getContentAsString()).path("loanId").asText());
        assertEquals(2, outboxPublisher.findByCaseId(loanId).size());

        // 10. Idempotency conflict (same key, changed amount) -> 409 Conflict
        String conflictingCreateBody = createBody.replace("1500.00", "2500.00");
        MvcResult conflictCreate = mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", createIdemKey)
                .content(conflictingCreateBody))
            .andExpect(status().isConflict())
            .andReturn();
        assertTrue(conflictCreate.getResponse().getContentAsString().contains("idempotency_conflict"));

        // 11. GET loan (Bearer + DPoP) by owner borrower -> 200; by non-owner borrower -> 403; missing -> 404
        String loanHtu = loansHtu + "/" + loanId;
        String fapiGetId = UUID.randomUUID().toString();
        mockMvc.perform(get("/api/v1/loans/" + loanId)
                .header("Authorization", "Bearer " + borrowerToken)
                .header("DPoP", buildDpopProof("GET", loanHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiGetId)
                .header("traceparent", traceparent))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiGetId));

        mockMvc.perform(get("/api/v1/loans/" + loanId)
                .header("Authorization", "DPoP " + otherBorrowerToken)
                .header("DPoP", buildDpopProof("GET", loanHtu, otherBorrowerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/loans/LOAN-DOES-NOT-EXIST")
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("GET", loansHtu + "/LOAN-DOES-NOT-EXIST", officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isNotFound());

        // GET loans by borrower query param (htu excludes query string per RFC 9449), plus MSF_AGENT -> 403
        mockMvc.perform(get("/api/v1/loans/" + loanId)
                .header("Authorization", "DPoP " + msfAgentToken)
                .header("DPoP", buildDpopProof("GET", loanHtu, msfAgentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/loans")
                .queryParam("borrowerId", "borrower-1")
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("GET", loansHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk());

        // 12. Principal spoofing BOLA check on repayment -> 403, zero mutation, zero repayment outbox event
        String payHtu = loanHtu + "/payments";
        String payBody = """
            {
              "payerId": "borrower-1",
              "amount": 500.00,
              "currency": "USD",
              "paymentReference": "PAY-2026-01"
            }
            """;
        mockMvc.perform(post("/api/v1/loans/" + loanId + "/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + otherBorrowerToken)
                .header("DPoP", buildDpopProof("POST", payHtu, otherBorrowerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "spoof-repay-" + UUID.randomUUID())
                .header("traceparent", traceparent)
                .content(payBody))
            .andExpect(status().isForbidden());

        assertTrue(outboxPublisher.findByCaseId(loanId).stream()
            .noneMatch(e -> LoanOrchestrationService.EVENT_LOAN_REPAYMENT_PROCESSED.equals(e.ceType())));
        assertTrue(outboxPublisher.findByCaseId(loanId).stream()
            .anyMatch(e -> e.payloadJson().contains("\"LOAN_REPAYMENT_DENIED\"")));

        MvcResult intactLoanResult = mockMvc.perform(get("/api/v1/loans/" + loanId)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("GET", loanHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andReturn();
        assertEquals(0, jsonMapper.readTree(intactLoanResult.getResponse().getContentAsString())
            .path("remainingBalance").path("amount").decimalValue().compareTo(new java.math.BigDecimal("1500.00")));

        // 13. Valid POST repayment + idempotency replay + 409 conflict + cross-scope shared idempotency key
        String payIdemKey = "loan-pay-" + UUID.randomUUID();
        String fapiPayId = UUID.randomUUID().toString();
        MvcResult payResult = mockMvc.perform(post("/api/v1/loans/" + loanId + "/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("POST", payHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiPayId)
                .header("X-Idempotency-Key", payIdemKey)
                .header("traceparent", traceparent)
                .content(payBody))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiPayId))
            .andExpect(header().string("X-Idempotency-Key", payIdemKey))
            .andReturn();
        String paymentId = jsonMapper.readTree(payResult.getResponse().getContentAsString()).path("paymentId").asText();

        MvcResult replayPay = mockMvc.perform(post("/api/v1/loans/" + loanId + "/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("POST", payHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", payIdemKey)
                .content(payBody))
            .andExpect(status().isOk())
            .andReturn();
        assertEquals(paymentId, jsonMapper.readTree(replayPay.getResponse().getContentAsString()).path("paymentId").asText());

        mockMvc.perform(post("/api/v1/loans/" + loanId + "/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("POST", payHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", payIdemKey)
                .content(payBody.replace("500.00", "700.00")))
            .andExpect(status().isConflict());

        // Distinct loan + borrower reusing the EXACT same payIdemKey succeeds with zero 409 Conflict
        String secondLoanCreateBody = createBody.replace("\"borrowerId\": \"borrower-1\"", "\"borrowerId\": \"borrower-99\"");
        MvcResult secondLoanResult = mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "loan-create-second-" + UUID.randomUUID())
                .content(secondLoanCreateBody))
            .andExpect(status().isCreated())
            .andReturn();
        String secondLoanId = jsonMapper.readTree(secondLoanResult.getResponse().getContentAsString()).path("loanId").asText();
        String secondPayHtu = loansHtu + "/" + secondLoanId + "/payments";
        String secondPayBody = """
            {
              "payerId": "borrower-99",
              "amount": 300.00,
              "currency": "USD",
              "paymentReference": "PAY-2026-02"
            }
            """;
        MvcResult secondPayResult = mockMvc.perform(post("/api/v1/loans/" + secondLoanId + "/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + otherBorrowerToken)
                .header("DPoP", buildDpopProof("POST", secondPayHtu, otherBorrowerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", payIdemKey)
                .content(secondPayBody))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Idempotency-Key", payIdemKey))
            .andReturn();
        JsonNode secondPayJson = jsonMapper.readTree(secondPayResult.getResponse().getContentAsString());
        assertEquals(payIdemKey, secondPayJson.path("idempotencyKey").asText());
        assertNotEquals(paymentId, secondPayJson.path("paymentId").asText());

        // 14. GET /api/v1/loans/{loanId}/payments enforces AuthN (401), RBAC (403), BOLA (403), and returns typed LoanPaymentHistoryResponse (200)
        String historyPath = "/api/v1/loans/" + loanId + "/payments";
        String historyHtu = loansHtu + "/" + loanId + "/payments";

        mockMvc.perform(get(historyPath)
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get(historyPath)
                .header("Authorization", "DPoP " + auditorToken)
                .header("DPoP", buildDpopProof("GET", historyHtu, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        mockMvc.perform(get(historyPath)
                .header("Authorization", "DPoP " + otherBorrowerToken)
                .header("DPoP", buildDpopProof("GET", historyHtu, otherBorrowerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        MvcResult ownerHistory = mockMvc.perform(get(historyPath)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("GET", historyHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode historyJson = jsonMapper.readTree(ownerHistory.getResponse().getContentAsString());
        assertEquals(loanId, historyJson.path("loanId").asText());
        assertEquals(1, historyJson.path("totalPayments").asInt());
        assertEquals(0, historyJson.path("totalAmountPaid").path("amount").decimalValue().compareTo(new java.math.BigDecimal("500.00")));
        assertEquals(paymentId, historyJson.path("payments").get(0).path("paymentId").asText());

        // 15. Idempotency lookup endpoint enforces AuthN, RBAC, BOLA principal isolation, and durable record state
        String idemLookupPath = "/api/v1/loans/idempotency/loan-repay/" + payIdemKey;
        String idemLookupHtu = loansHtu + "/idempotency/loan-repay/" + payIdemKey;

        mockMvc.perform(get(idemLookupPath)
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get(idemLookupPath)
                .header("Authorization", "DPoP " + auditorToken)
                .header("DPoP", buildDpopProof("GET", idemLookupHtu, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isForbidden());

        MvcResult ownerLookup = mockMvc.perform(get(idemLookupPath)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("GET", idemLookupHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode lookupJson = jsonMapper.readTree(ownerLookup.getResponse().getContentAsString());
        assertEquals("loan-repay", lookupJson.path("operation").asText());
        assertEquals(payIdemKey, lookupJson.path("idempotencyKey").asText());
        assertEquals(200, lookupJson.path("outcomeStatus").asInt());
        assertFalse(lookupJson.path("requestHash").asText().isBlank());

        // BOLA isolation: another borrower cannot read officer-1's loan-create idempotency record (RFC 9457 ProblemDetails 404)
        String officerCreateLookupPath = "/api/v1/loans/idempotency/loan-create/" + createIdemKey;
        String officerCreateLookupHtu = loansHtu + "/idempotency/loan-create/" + createIdemKey;
        MvcResult bolaNotFound = mockMvc.perform(get(officerCreateLookupPath)
                .header("Authorization", "DPoP " + otherBorrowerToken)
                .header("DPoP", buildDpopProof("GET", officerCreateLookupHtu, otherBorrowerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isNotFound())
            .andReturn();
        assertTrue(bolaNotFound.getResponse().getContentAsString().contains("resource_not_found"));

        // Invalid operation slug fails closed with 400 Bad Request
        String invalidOpPath = "/api/v1/loans/idempotency/unknown-op/" + createIdemKey;
        String invalidOpHtu = loansHtu + "/idempotency/unknown-op/" + createIdemKey;
        mockMvc.perform(get(invalidOpPath)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("GET", invalidOpHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isBadRequest());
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
