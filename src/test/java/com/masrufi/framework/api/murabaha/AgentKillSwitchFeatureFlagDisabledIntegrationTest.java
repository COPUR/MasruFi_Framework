package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.AgentKillSwitchRepositoryPort;
import com.masrufi.framework.application.murabaha.KillSwitchProperties;
import com.masrufi.framework.domain.murabaha.journey.AgentKillSwitch;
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
class AgentKillSwitchFeatureFlagDisabledIntegrationTest {

    private static final String TEST_KID = "ks-off-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";
    private static final String BASE_HOST = "http://localhost";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KillSwitchProperties killSwitchProperties;

    @Autowired
    private AgentKillSwitchRepositoryPort killSwitchRepository;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureFapi2(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add(
            "masrufi.security.fapi2.public-keys-json",
            AgentKillSwitchFeatureFlagDisabledIntegrationTest::issuerJwksJson
        );
    }

    @Test
    void defaultsToDisabledForInstantRollbackWhileStillEnforcingRbac() throws Exception {
        assertFalse(killSwitchProperties.isEnabled(), "MSF_KILL_SWITCH_ENABLED must default to false");

        String auditorToken = buildSignedJwt("sharia-auditor-off", List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);
        String agentToken = buildSignedJwt("agent-ks-off-1", List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String engagePath = "/api/v1/msf/agents/agent-ks-off-1/kill-switch/engage";
        String statusPath = "/api/v1/msf/agents/agent-ks-off-1/kill-switch";

        // RBAC still blocks ROLE_MSF_AGENT with 403 even when feature flag is off
        mockMvc.perform(post(engagePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + agentToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + engagePath, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "ks-off-agent-" + UUID.randomUUID())
                .content("{\"reason\":\"Unauthorized attempt\"}"))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Authorized auditor receives 503 problem+json when feature flag is false
        mockMvc.perform(post(engagePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + auditorToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + engagePath, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "ks-off-auditor-" + UUID.randomUUID())
                .content("{\"reason\":\"Flag off check\"}"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("kill_switch_feature_disabled"));

        mockMvc.perform(get(statusPath)
                .header("Authorization", "Bearer " + auditorToken)
                .header("DPoP", buildDpopProof("GET", BASE_HOST + statusPath, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString()))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("kill_switch_feature_disabled"));

        // Instant rollback: even with a persisted engaged row, Murabaha request succeeds when flag is false
        killSwitchRepository.save(
            AgentKillSwitch.engageNew("agent-ks-off-1", "Persisted before rollback", "sharia-auditor-off", Instant.now())
        );

        String mandatePath = "/api/v1/msf/mandates";
        MvcResult mndResult = mockMvc.perform(post(mandatePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + agentToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + mandatePath, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "mnd-off-" + UUID.randomUUID())
                .content("""
                    {
                      "agentId": "agent-ks-off-1",
                      "customerId": "cust-ks-off-1",
                      "scopes": ["msf:murabaha:request"],
                      "maxFinancingMinor": 50000000,
                      "dailyAggregateCapMinor": 100000000,
                      "currency": "AED",
                      "allowedAssetCategories": ["VEHICLE"],
                      "expiresAt": "2028-12-31T23:59:59Z"
                    }
                    """))
            .andExpect(status().isCreated())
            .andReturn();
        String mandateId = jsonMapper.readTree(mndResult.getResponse().getContentAsString()).path("mandateId").asText();

        String reqPath = "/api/v1/msf/murabaha/requests";
        mockMvc.perform(post(reqPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + agentToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + reqPath, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "req-off-" + UUID.randomUUID())
                .content("""
                    {
                      "mandateId": "%s",
                      "customerId": "cust-ks-off-1",
                      "assetCategory": "VEHICLE",
                      "assetDescription": "Cargo Van",
                      "supplierRef": "sup-ae-202",
                      "costPriceMinor": 10000000,
                      "proposedMarkupMinor": 500000,
                      "currency": "AED",
                      "installmentCount": 12,
                      "shariaRuleVersion": "SB-MUR-2026.1"
                    }
                    """.formatted(mandateId)))
            .andExpect(status().isCreated());
    }

    private static String buildSignedJwt(String subject, List<String> roles, KeyPair dpopKey) throws Exception {
        Instant now = Instant.now();
        Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", TEST_KID);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", ISSUER);
        payload.put("aud", AUDIENCE);
        payload.put("sub", subject);
        payload.put("roles", roles);
        payload.put("iat", now.getEpochSecond());
        payload.put("exp", now.plusSeconds(300).getEpochSecond());
        payload.put("cnf", Map.of("jkt", computeEcJwkThumbprint((ECPublicKey) dpopKey.getPublic())));

        ObjectMapper mapper = new ObjectMapper();
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String signingInput = enc.encodeToString(mapper.writeValueAsBytes(header))
            + "." + enc.encodeToString(mapper.writeValueAsBytes(payload));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(ISSUER_KEY.getPrivate());
        signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + enc.encodeToString(signer.sign());
    }

    private static String buildDpopProof(String htm, String htu, String accessToken, KeyPair dpopKey) throws Exception {
        ECPublicKey ecPub = (ECPublicKey) dpopKey.getPublic();
        Map<String, Object> header = Map.of("typ", "dpop+jwt", "alg", "ES256", "jwk", ecPublicJwkMap(ecPub));
        Map<String, Object> payload = Map.of(
            "jti", UUID.randomUUID().toString(),
            "htm", htm,
            "htu", htu,
            "iat", Instant.now().getEpochSecond(),
            "ath", Fapi2JwsVerifier.computeSha256Base64Url(accessToken.getBytes(StandardCharsets.US_ASCII))
        );
        ObjectMapper mapper = new ObjectMapper();
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String signingInput = enc.encodeToString(mapper.writeValueAsBytes(header))
            + "." + enc.encodeToString(mapper.writeValueAsBytes(payload));
        Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
        signer.initSign(dpopKey.getPrivate());
        signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + enc.encodeToString(signer.sign());
    }

    private static String issuerJwksJson() {
        try {
            RSAPublicKey pub = (RSAPublicKey) ISSUER_KEY.getPublic();
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            Map<String, Object> jwk = Map.of(
                "kty", "RSA", "kid", TEST_KID, "alg", "RS256", "use", "sig",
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
            "kty", "EC", "crv", "P-256",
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
        return (raw.length > 1 && raw[0] == 0) ? Arrays.copyOfRange(raw, 1, raw.length) : raw;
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
