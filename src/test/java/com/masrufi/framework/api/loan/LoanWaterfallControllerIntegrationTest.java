package com.masrufi.framework.api.loan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.waterfall.PaymentWaterfallLedgerPort;
import com.masrufi.framework.application.waterfall.WaterfallAllocationResult;
import java.math.BigDecimal;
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
class LoanWaterfallControllerIntegrationTest {

    private static final String TEST_KID = "loan-wf-test-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair OFFICER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair BORROWER_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair OTHER_BORROWER_DPOP_KEY = generateEcKeyPair();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OutboxPublishPort outboxPublisher;

    @Autowired
    private PaymentWaterfallLedgerPort waterfallLedgerPort;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureFapi2Properties(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", LoanWaterfallControllerIntegrationTest::issuerJwksJson);
    }

    @Test
    void enforcesFapi2DpopBolaIdempotencyAndWaterfallAllocationWithOutboxAudit() throws Exception {
        String officerToken = buildSignedJwt("loan-officer-1", List.of("LOAN_OFFICER"), OFFICER_DPOP_KEY);
        String borrowerToken = buildSignedJwt("borrower-1", List.of("BORROWER"), BORROWER_DPOP_KEY);
        String otherBorrowerToken = buildSignedJwt("borrower-99", List.of("BORROWER"), OTHER_BORROWER_DPOP_KEY);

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
        String waterfallPath = "/api/v1/loans/" + loanId + "/payments/waterfall";
        String waterfallHtu = "http://localhost" + waterfallPath;

        String waterfallBody = """
            {
              "payerId": "borrower-1",
              "paymentAmount": 250.00,
              "currency": "USD",
              "existingFeesDue": 30.00,
              "accruedInterestDue": 70.00,
              "principalDue": 1000.00,
              "overdueInstallmentAmount": 0.00,
              "daysPastDue": 0,
              "accountMode": "CONVENTIONAL_BANKING",
              "feeAuthorizedByAgreement": true,
              "activeValidationDispute": false,
              "paymentReceivedDate": "%s",
              "creditedDate": "%s",
              "paymentReference": "WF-IT-1"
            }
            """.formatted(today, today);

        // BOLA: other borrower cannot allocate waterfall payment for borrower-1
        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + otherBorrowerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, otherBorrowerToken, OTHER_BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-bola")
                .header("traceparent", traceparent)
                .content(waterfallBody))
            .andExpect(status().isForbidden());

        // Authorized borrower executes waterfall payment
        String fapiId = UUID.randomUUID().toString();
        MvcResult first = mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", fapiId)
                .header("X-Idempotency-Key", "wf-it-pay-1")
                .header("traceparent", traceparent)
                .content(waterfallBody))
            .andExpect(status().isOk())
            .andExpect(header().string("X-FAPI-Interaction-ID", fapiId))
            .andExpect(header().string("X-Idempotency-Key", "wf-it-pay-1"))
            .andReturn();

        JsonNode resultJson = jsonMapper.readTree(first.getResponse().getContentAsString());
        assertEquals(0, new BigDecimal("30.00").compareTo(resultJson.path("feesApplied").path("amount").decimalValue()));
        assertEquals(0, new BigDecimal("70.00").compareTo(resultJson.path("interestApplied").path("amount").decimalValue()));
        assertEquals(0, new BigDecimal("150.00").compareTo(resultJson.path("principalApplied").path("amount").decimalValue()));
        assertEquals(0, new BigDecimal("850.00").compareTo(resultJson.path("totalRemainingBalance").path("amount").decimalValue()));
        assertTrue(resultJson.path("compliance").path("tilaCompliant").asBoolean());
        assertTrue(resultJson.path("compliance").path("respaCompliant").asBoolean());
        assertTrue(resultJson.path("compliance").path("fdcpaCompliant").asBoolean());

        // Idempotent replay returns identical allocationId
        MvcResult replay = mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-pay-1")
                .header("traceparent", traceparent)
                .content(waterfallBody))
            .andExpect(status().isOk())
            .andReturn();
        assertEquals(
            resultJson.path("allocationId").asText(),
            jsonMapper.readTree(replay.getResponse().getContentAsString()).path("allocationId").asText()
        );

        // Conflicting payload with same idempotency key -> 409 Conflict
        mockMvc.perform(post(waterfallPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + borrowerToken)
                .header("DPoP", buildDpopProof("POST", waterfallHtu, borrowerToken, BORROWER_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("X-Idempotency-Key", "wf-it-pay-1")
                .header("traceparent", traceparent)
                .content(waterfallBody.replace("250.00", "260.00")))
            .andExpect(status().isConflict());

        // Outbox contains waterfall CloudEvent
        List<MurabahaOutboxEvent> events = outboxPublisher.findByCaseId(loanId);
        assertTrue(events.stream().anyMatch(e -> "evt.msf.loan.waterfall-allocated.v1".equals(e.ceType())));

        // Durable JPA ledger contains persisted waterfall record
        List<WaterfallAllocationResult> ledgerRecords = waterfallLedgerPort.findByLoanId(loanId);
        assertEquals(1, ledgerRecords.size());
        assertEquals(resultJson.path("allocationId").asText(), ledgerRecords.get(0).allocationId());
        assertEquals(0, new BigDecimal("150.00").compareTo(ledgerRecords.get(0).principalApplied().getAmount()));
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
        String compact = signJwt(header, claims, dpopKey, "SHA256withECDSA");
        // Convert DER signature to IEEE P1363 if needed? Check how LoanControllerIntegrationTest does it
        return compact;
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
