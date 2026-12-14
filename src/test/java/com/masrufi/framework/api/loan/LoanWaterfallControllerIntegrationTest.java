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
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.loan.LoanOrchestrationService;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.service.LoanService;
import com.masrufi.framework.application.waterfall.PaymentAllocationWaterfallService;
import com.masrufi.framework.application.waterfall.PaymentWaterfallCommand;
import com.masrufi.framework.application.waterfall.PaymentWaterfallLedgerPort;
import com.masrufi.framework.application.waterfall.PaymentWaterfallProperties;
import com.masrufi.framework.application.waterfall.WaterfallAccountMode;
import com.masrufi.framework.application.waterfall.WaterfallAllocationResult;
import com.masrufi.framework.domain.common.Money;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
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
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
class LoanWaterfallControllerIntegrationTest {

    private static final String TEST_KID = "loan-wf-test-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair OFFICER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair ADMIN_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair BORROWER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair OTHER_BORROWER_DPOP_KEY = generateEcKeyPair();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OutboxPublishPort outboxPublisher;

    @Autowired
    private PaymentWaterfallLedgerPort waterfallLedgerPort;

    @Autowired
    private LoanService loanService;

    @Autowired
    private IdempotencyRepositoryPort idempotencyRepository;

    @Autowired
    private AuditService auditService;

    @Autowired
    private ObjectMapper springObjectMapper;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureFapi2Properties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", LoanWaterfallControllerIntegrationTest::issuerJwksJson);
    }

    @Test
    void enforcesServicerRbacQardHassanGuardsCharitySegregationLosslessLedgerAndIdempotency() throws Exception {
        String officerToken = buildSignedJwt("loan-officer-1", List.of("LOAN_OFFICER"), OFFICER_DPOP_KEY);
        String adminToken = buildSignedJwt("admin-1", List.of("ADMIN"), ADMIN_DPOP_KEY);
        String borrowerToken = buildSignedJwt("borrower-1", List.of("BORROWER"), BORROWER_DPOP_KEY);
        String customerToken = buildSignedJwt("borrower-1", List.of("CUSTOMER"), OTHER_BORROWER_DPOP_KEY);

        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String loansHtu = "http://localhost/api/v1/loans";
        LocalDate today = LocalDate.now();

        String createBody = """
            {
              "lenderId": "lender-1",
              "borrowerId": "borrower-1",
              "asset": {
                "type": "EQUITY",
                "ticker": "HLAL",
                "quantity": 10.00
              },
              "principalAmount": 1000.00,
              "currency": "USD",
              "repaymentDate": "%s",
              "purpose": "Waterfall controller integration test"
            }
            """.formatted(today.plusMonths(6));

        MvcResult created = mockMvc.perform(post("/api/v1/loans")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", loansHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-create-1")
                .header("traceparent", traceparent)
                .content(createBody))
            .andExpect(status().isCreated())
            .andReturn();

        String loanId = jsonMapper.readTree(created.getResponse().getContentAsString()).path("loanId").asText();
        String loanHtu = loansHtu + "/" + loanId;
        String waterfallPath = "/api/v1/loans/" + loanId + "/payments/waterfall";
        String waterfallHtu = "http://localhost" + waterfallPath;

        String shariaWaterfallBody = """
            {
              "payerId": "borrower-1",
              "paymentAmount": 250.00,
              "currency": "USD",
              "existingFeesDue": 10.00,
              "accruedInterestDue": 0.00,
              "principalDue": 1000.00,
              "overdueInstallmentAmount": 500.00,
              "daysPastDue": 20,
              "accountMode": "SHARIA_ZERO_RIBA",
              "feeAuthorizedByAgreement": true,
              "activeValidationDispute": false,
              "paymentReceivedDate": "%s",
              "creditedDate": "%s",
              "paymentReference": "WF-IT-1"
            }
            """.formatted(today, today);

        // 1. BORROWER and CUSTOMER cannot call servicing-parameterized waterfall endpoint -> 403 Forbidden
        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-borrower-forbidden")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody))
            .andExpect(status().isForbidden());

        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + customerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, customerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-customer-forbidden")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody))
            .andExpect(status().isForbidden());

        // 2. QardHassanLoan rejects CONVENTIONAL_BANKING and accruedInterestDue > 0 -> 400 Bad Request
        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-conventional")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody.replace("SHARIA_ZERO_RIBA", "CONVENTIONAL_BANKING")))
            .andExpect(status().isBadRequest());

        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-interest")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody.replace("\"accruedInterestDue\": 0.00", "\"accruedInterestDue\": 25.00")))
            .andExpect(status().isBadRequest());

        // 3. TILA prompt crediting violation (creditedDate > paymentReceivedDate) -> 400 Bad Request
        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-tila-fail")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody.replace(
                    "\"creditedDate\": \"" + today + "\"",
                    "\"creditedDate\": \"" + today.plusDays(1) + "\""
                )))
            .andExpect(status().isBadRequest());

        // 4. OpenAPI required fields (@NotNull Integer / Boolean) and UUID header enforcement -> 400 Bad Request
        String missingRequiredFieldBody = """
            {
              "payerId": "borrower-1",
              "paymentAmount": 250.00,
              "currency": "USD",
              "existingFeesDue": 0.00,
              "accruedInterestDue": 0.00,
              "principalDue": 1000.00,
              "overdueInstallmentAmount": 0.00,
              "accountMode": "SHARIA_ZERO_RIBA",
              "paymentReceivedDate": "%s",
              "creditedDate": "%s"
            }
            """.formatted(today, today);
        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-missing-req")
                .header("traceparent", traceparent)
                .content(missingRequiredFieldBody))
            .andExpect(status().isBadRequest());

        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", "not-a-uuid")
                .header("X-Idempotency-Key", "wf-it-bad-fapi")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody))
            .andExpect(status().isBadRequest());

        // 5. Authorized LOAN_OFFICER executes SHARIA_ZERO_RIBA waterfall payment with AAOIFI charity segregation
        String fapiId = UUID.randomUUID().toString();
        MvcResult first = mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiId)
                .header("X-Idempotency-Key", "wf-it-pay-1")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiId))
            .andExpect(header().string("X-Idempotency-Key", "wf-it-pay-1"))
            .andReturn();

        JsonNode resultJson = jsonMapper.readTree(first.getResponse().getContentAsString());
        assertEquals(0, new BigDecimal("10.00").compareTo(resultJson.path("feesApplied").path("amount").decimalValue()));
        assertEquals(0, new BigDecimal("25.00").compareTo(resultJson.path("charityAmountRouted").path("amount").decimalValue()));
        assertEquals(0, new BigDecimal("0.00").compareTo(resultJson.path("interestApplied").path("amount").decimalValue()));
        assertEquals(0, new BigDecimal("215.00").compareTo(resultJson.path("principalApplied").path("amount").decimalValue()));
        assertEquals(0, new BigDecimal("785.00").compareTo(resultJson.path("totalRemainingBalance").path("amount").decimalValue()));
        assertTrue(resultJson.path("compliance").path("tilaCompliant").asBoolean());
        assertTrue(resultJson.path("compliance").path("respaCompliant").asBoolean());
        assertTrue(resultJson.path("compliance").path("fdcpaCompliant").asBoolean());

        // QardHassanLoan balance updated atomically: GET /api/v1/loans/{loanId} reflects 785.00 remaining
        MvcResult loanAfter = mockMvc.perform(get("/api/v1/loans/" + loanId)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("GET", loanHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode loanAfterJson = jsonMapper.readTree(loanAfter.getResponse().getContentAsString());
        assertEquals(0, new BigDecimal("215.00").compareTo(loanAfterJson.path("amountRepaid").path("amount").decimalValue()));
        assertEquals(0, new BigDecimal("785.00").compareTo(loanAfterJson.path("remainingBalance").path("amount").decimalValue()));

        // 6. Idempotent replay returns identical allocationId without double-repaying loan
        MvcResult replay = mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-pay-1")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody))
            .andExpect(status().isOk())
            .andReturn();
        assertEquals(
            resultJson.path("allocationId").asText(),
            jsonMapper.readTree(replay.getResponse().getContentAsString()).path("allocationId").asText()
        );

        // 7. Conflicting payload on previously omitted field (overdueInstallmentAmount) -> 409 Conflict
        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-pay-1")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody.replace("\"overdueInstallmentAmount\": 500.00", "\"overdueInstallmentAmount\": 400.00")))
            .andExpect(status().isConflict());

        // Cross-actor reuse of same X-Idempotency-Key on same loanId -> 409 Conflict (no 500 DataIntegrityViolationException)
        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + adminToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, adminToken, ADMIN_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-pay-1")
                .header("traceparent", traceparent)
                .content(shariaWaterfallBody))
            .andExpect(status().isConflict());

        // 8. Fee-free payment during 15d grace period succeeds even when feeAuthorizedByAgreement=false
        String graceBody = """
            {
              "payerId": "borrower-1",
              "paymentAmount": 85.00,
              "currency": "USD",
              "existingFeesDue": 0.00,
              "accruedInterestDue": 0.00,
              "principalDue": 785.00,
              "overdueInstallmentAmount": 250.00,
              "daysPastDue": 10,
              "accountMode": "SHARIA_ZERO_RIBA",
              "feeAuthorizedByAgreement": false,
              "activeValidationDispute": false,
              "paymentReceivedDate": "%s",
              "creditedDate": "%s",
              "paymentReference": "WF-GRACE-2"
            }
            """.formatted(today, today);
        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + officerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, officerToken, OFFICER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-pay-grace")
                .header("traceparent", traceparent)
                .content(graceBody))
            .andExpect(status().isOk());

        // 9. Outbox contains waterfall CloudEvent with segregated charityAmountRouted
        List<MurabahaOutboxEvent> events = outboxPublisher.findByCaseId(loanId);
        MurabahaOutboxEvent wfEvent = events.stream()
            .filter(e -> "evt.msf.loan.waterfall-allocated.v1".equals(e.ceType()))
            .findFirst()
            .orElseThrow();
        JsonNode wfPayload = jsonMapper.readTree(wfEvent.payloadJson());
        assertEquals(0, new BigDecimal("25.00").compareTo(wfPayload.path("charityAmountRouted").decimalValue()));
        assertTrue(wfPayload.path("charityRouted").asBoolean());

        // 10. Lossless JPA ledger round-trip rehydrates all flags, notes, dates, reference, and charityAmountRouted
        List<WaterfallAllocationResult> ledgerRecords = waterfallLedgerPort.findByLoanId(loanId);
        assertEquals(2, ledgerRecords.size());
        WaterfallAllocationResult firstPersisted = ledgerRecords.get(0);
        assertEquals(resultJson.path("allocationId").asText(), firstPersisted.allocationId());
        assertEquals(0, new BigDecimal("215.00").compareTo(firstPersisted.principalApplied().getAmount()));
        assertEquals(0, new BigDecimal("25.00").compareTo(firstPersisted.charityAmountRouted().getAmount()));
        assertEquals(today, firstPersisted.paymentReceivedDate());
        assertEquals(today, firstPersisted.creditedDate());
        assertEquals("WF-IT-1", firstPersisted.paymentReference());
        assertFalse(firstPersisted.compliance().complianceNotes().isEmpty());
        assertNotEquals("Persisted ledger record", firstPersisted.lateFeeAssessment().assessmentReason());

        WaterfallAllocationResult gracePersisted = ledgerRecords.get(1);
        assertTrue(gracePersisted.lateFeeAssessment().gracePeriodApplied());
        assertEquals("WF-GRACE-2", gracePersisted.paymentReference());

        // 11. Expired 24h TTL key reuse against real Flyway/JPA schema succeeds cleanly without 500
        MutableClock mutableClock = new MutableClock(Instant.now());
        PaymentAllocationWaterfallService realWaterfallWithPort = new PaymentAllocationWaterfallService(
            new PaymentWaterfallProperties(),
            waterfallLedgerPort,
            mutableClock
        );
        LoanOrchestrationService orchestrationWithClock = new LoanOrchestrationService(
            loanService,
            idempotencyRepository,
            outboxPublisher,
            auditService,
            realWaterfallWithPort,
            springObjectMapper,
            mutableClock
        );
        WaterfallAllocationResult beforeExpiry = transactionTemplate.execute(status ->
            orchestrationWithClock.processWaterfallPayment(
                new PaymentWaterfallCommand(
                    loanId, "borrower-1",
                    new Money(new BigDecimal("50.00"), "USD"),
                    Money.ofZero("USD"), Money.ofZero("USD"),
                    new Money(new BigDecimal("700.00"), "USD"),
                    Money.ofZero("USD"), 0,
                    WaterfallAccountMode.SHARIA_ZERO_RIBA,
                    true, false, null, today, today, BigDecimal.ZERO,
                    UUID.randomUUID().toString(), "wf-it-ttl-key", "WF-TTL-1"
                ),
                null, null, traceparent, "loan-officer-1", true
            )
        );
        mutableClock.advance(Duration.ofHours(25));
        WaterfallAllocationResult afterExpiry = transactionTemplate.execute(status ->
            orchestrationWithClock.processWaterfallPayment(
                new PaymentWaterfallCommand(
                    loanId, "borrower-1",
                    new Money(new BigDecimal("50.00"), "USD"),
                    Money.ofZero("USD"), Money.ofZero("USD"),
                    new Money(new BigDecimal("650.00"), "USD"),
                    Money.ofZero("USD"), 0,
                    WaterfallAccountMode.SHARIA_ZERO_RIBA,
                    true, false, null, today, today, BigDecimal.ZERO,
                    UUID.randomUUID().toString(), "wf-it-ttl-key", "WF-TTL-2"
                ),
                null, null, traceparent, "loan-officer-1", true
            )
        );
        assertNotEquals(beforeExpiry.allocationId(), afterExpiry.allocationId());
        assertEquals(0, new BigDecimal("600.00").compareTo(
            loanService.getRemainingBalance(loanId, "loan-officer-1", true, UUID.randomUUID().toString()).getAmount()
        ));
        assertEquals(4, waterfallLedgerPort.findByLoanId(loanId).size());
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant initial) {
            this.instant = initial;
        }

        void advance(Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    private static String buildSignedJwt(String subject, List<String> roles, KeyPair dpopKey) throws Exception {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", TEST_KID);
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", ISSUER);
        claims.put("aud", AUDIENCE);
        claims.put("sub", subject);
        claims.put("roles", roles);
        claims.put("iat", now);
        claims.put("exp", now + 300);
        claims.put("cnf", Map.of("jkt", computeEcJkt((ECPublicKey) dpopKey.getPublic())));
        return signJwt(header, claims, ISSUER_KEY, "SHA256withRSA");
    }

    private static String buildDpopProof(String htm, String htu, String accessToken, KeyPair dpopKey) throws Exception {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("typ", "dpop+jwt");
        header.put("alg", "ES256");
        header.put("jwk", ecJwk((ECPublicKey) dpopKey.getPublic()));
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("htm", htm);
        claims.put("htu", htu);
        claims.put("iat", now);
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(accessToken.getBytes(StandardCharsets.US_ASCII));
        claims.put("ath", Base64.getUrlEncoder().withoutPadding().encodeToString(digest));
        return signJwt(header, claims, dpopKey, "SHA256withECDSA");
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey rsa = (RSAPublicKey) ISSUER_KEY.getPublic();
            Map<String, Object> jwk = new LinkedHashMap<>();
            jwk.put("kty", "RSA");
            jwk.put("kid", TEST_KID);
            jwk.put("use", "sig");
            jwk.put("alg", "RS256");
            jwk.put("n", toBase64UrlUnsigned(rsa.getModulus()));
            jwk.put("e", toBase64UrlUnsigned(rsa.getPublicExponent()));
            return new ObjectMapper().writeValueAsString(Map.of("keys", List.of(jwk)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Map<String, Object> ecJwk(ECPublicKey key) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("x", toBase64UrlFixed(key.getW().getAffineX(), 32));
        jwk.put("y", toBase64UrlFixed(key.getW().getAffineY(), 32));
        return jwk;
    }

    private static String computeEcJkt(ECPublicKey key) throws Exception {
        String canonical = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\""
            + toBase64UrlFixed(key.getW().getAffineX(), 32)
            + "\",\"y\":\""
            + toBase64UrlFixed(key.getW().getAffineY(), 32) + "\"}";
        byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(canonical.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
    }

    private static String signJwt(Map<String, Object> header, Map<String, Object> claims, KeyPair keyPair, String alg)
        throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String h = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(mapper.writeValueAsString(header).getBytes(StandardCharsets.UTF_8));
        String p = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(mapper.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8));
        String signingInput = h + "." + p;
        Signature signature = Signature.getInstance(alg);
        signature.initSign(keyPair.getPrivate());
        signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
        byte[] sigBytes = signature.sign();
        if ("SHA256withECDSA".equals(alg)) {
            sigBytes = derToJose(sigBytes, 64);
        }
        return signingInput + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sigBytes);
    }

    private static byte[] derToJose(byte[] der, int outputLength) {
        int offset = 2;
        if ((der[1] & 0x80) != 0) {
            offset += (der[1] & 0x7f);
        }
        int rLen = der[offset + 1] & 0xff;
        byte[] r = Arrays.copyOfRange(der, offset + 2, offset + 2 + rLen);
        int sStart = offset + 2 + rLen;
        int sLen = der[sStart + 1] & 0xff;
        byte[] s = Arrays.copyOfRange(der, sStart + 2, sStart + 2 + sLen);
        byte[] out = new byte[outputLength];
        int half = outputLength / 2;
        copyUnsigned(r, out, 0, half);
        copyUnsigned(s, out, half, half);
        return out;
    }

    private static void copyUnsigned(byte[] src, byte[] dst, int dstOffset, int len) {
        int start = 0;
        while (start < src.length && src[start] == 0) {
            start++;
        }
        int copyLen = Math.min(len, src.length - start);
        System.arraycopy(src, src.length - copyLen, dst, dstOffset + (len - copyLen), copyLen);
    }

    private static String toBase64UrlUnsigned(BigInteger val) {
        byte[] bytes = val.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String toBase64UrlFixed(BigInteger val, int size) {
        byte[] raw = val.toByteArray();
        byte[] out = new byte[size];
        copyUnsigned(raw, out, 0, size);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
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
}
