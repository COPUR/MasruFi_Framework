package com.masrufi.framework.api.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.infrastructure.security.Fapi2SecurityProperties;
import com.masrufi.framework.infrastructure.security.LocalOidcIssuerService;
import com.masrufi.framework.infrastructure.security.LocalOidcProperties;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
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
class LocalOidcAndOperatorUiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper mapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureLocalIssuer(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.auth-mode", () -> "local-issuer");
        registry.add("masrufi.security.public-base-url", () -> "http://localhost:18200");
        registry.add("masrufi.security.fapi2.issuer", () -> "http://localhost:18200");
        registry.add("masrufi.security.fapi2.audience", () -> "https://api.masrufi.example");
        registry.add("masrufi.security.local-issuer.agent-username", () -> "agent-1");
        registry.add("masrufi.security.local-issuer.agent-password", () -> "test-agent-secret-pass");
        registry.add("masrufi.security.local-issuer.signer-username", () -> "human-signer-01");
        registry.add("masrufi.security.local-issuer.signer-password", () -> "test-signer-secret-pass");
    }

    @Test
    void servesSameOriginOperatorDashboardAndIssuesDpopBoundTokensViaLocalOidc() throws Exception {
        // 1. Root redirects relative to /dashboard/
        mockMvc.perform(get("/"))
            .andExpect(status().isFound())
            .andExpect(header().string("Location", "/dashboard/"));

        // 2. Dashboard page loads without auth (tokens obtained via /oauth/token)
        MvcResult dash = mockMvc.perform(get("/dashboard/"))
            .andExpect(status().isOk())
            .andReturn();
        String dashHtml = dash.getResponse().getContentAsString();
        assertTrue(dashHtml.contains("MasruFi Murabaha Operator"));
        assertTrue(dashHtml.contains("id=\"agentSignAttemptBtn\""));
        assertTrue(dashHtml.contains("id=\"preSignScheduleAttemptBtn\""));
        assertTrue(dashHtml.contains("id=\"revokeMandateBtn\""));
        assertTrue(dashHtml.contains("id=\"payInstalmentBtn\""));
        assertTrue(dashHtml.contains("id=\"settleEarlyBtn\""));
        assertTrue(dashHtml.contains("id=\"outstandingBalanceValue\""));
        assertTrue(dashHtml.contains("id=\"shariaAssetInput\""));
        assertTrue(dashHtml.contains("id=\"runShariaCheckBtn\""));

        // 3. OIDC discovery and JWKS endpoints expose public key only
        MvcResult oidc = mockMvc.perform(get("/.well-known/openid-configuration"))
            .andExpect(status().isOk())
            .andReturn();
        assertTrue(oidc.getResponse().getContentAsString().contains("jwks_uri"));

        MvcResult jwks = mockMvc.perform(get("/jwks.json"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode jwksNode = mapper.readTree(jwks.getResponse().getContentAsString());
        assertEquals(1, jwksNode.path("keys").size());
        assertTrue(jwksNode.path("keys").get(0).path("d").isMissingNode());

        // 4. Bad password fails closed with 401
        KeyPair dpopKey = generateEcKeyPair();
        Map<String, Object> dpopJwk = ecJwk((ECPublicKey) dpopKey.getPublic());
        String badReq = mapper.writeValueAsString(Map.of(
            "username", "agent-1",
            "password", "wrong-pass",
            "dpopJwk", dpopJwk
        ));
        mockMvc.perform(post("/oauth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(badReq))
            .andExpect(status().isUnauthorized());

        // 5. Valid agent credentials issue DPoP-bound token accepted by Fapi2AuthenticationFilter
        String goodReq = mapper.writeValueAsString(Map.of(
            "username", "agent-1",
            "password", "test-agent-secret-pass",
            "dpopJwk", dpopJwk
        ));
        MvcResult tokenRes = mockMvc.perform(post("/oauth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(goodReq))
            .andExpect(status().isOk())
            .andReturn();
        String accessToken = mapper.readTree(tokenRes.getResponse().getContentAsString()).path("access_token").asText();

        String mandateBody = """
            {
              "agentId": "agent-1",
              "customerId": "cust-1",
              "scopes": ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
              "maxFinancingMinor": 20000000,
              "dailyAggregateCapMinor": 20000000,
              "currency": "AED",
              "allowedAssetCategories": ["car"],
              "expiresAt": "%s"
            }
            """.formatted(Instant.now().plusSeconds(86400));

        String dpopProof = buildDpopProof("POST", "http://localhost/api/v1/msf/mandates", accessToken, dpopKey);
        mockMvc.perform(post("/api/v1/msf/mandates")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "DPoP " + accessToken)
                .header("DPoP", dpopProof)
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "ui-it-mandate-1")
                .content(mandateBody))
            .andExpect(status().isCreated());

        // 6. Signer credentials issue ROLE_HUMAN_SIGNER token
        String signerReq = mapper.writeValueAsString(Map.of(
            "username", "human-signer-01",
            "password", "test-signer-secret-pass",
            "dpopJwk", dpopJwk
        ));
        MvcResult signerRes = mockMvc.perform(post("/oauth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(signerReq))
            .andExpect(status().isOk())
            .andReturn();
        assertTrue(signerRes.getResponse().getContentAsString().contains("ROLE_HUMAN_SIGNER"));
        assertTrue(signerRes.getResponse().getContentAsString().contains("ROLE_MSF_CUSTOMER"));

        // 7. Non-loopback PUBLIC_BASE_URL must fail closed when local-issuer is requested
        LocalOidcProperties prodLike = new LocalOidcProperties();
        prodLike.setAuthMode("local-issuer");
        prodLike.setPublicBaseUrl("https://api.masrufi.example");
        assertThrows(
            IllegalStateException.class,
            () -> new LocalOidcIssuerService(prodLike, new Fapi2SecurityProperties(), mapper, Clock.systemUTC())
        );

        // 8. External authMode disables local issuer cleanly
        LocalOidcProperties ext = new LocalOidcProperties();
        ext.setAuthMode("external");
        ext.setPublicBaseUrl("https://api.masrufi.example");
        LocalOidcIssuerService disabled = new LocalOidcIssuerService(
            ext,
            new Fapi2SecurityProperties(),
            mapper,
            Clock.systemUTC()
        );
        assertFalse(disabled.isEnabled());
        assertTrue(disabled.getTrustedPublicKeys().isEmpty());
        mockMvc.perform(get("/dashboard"))
            .andExpect(status().isFound())
            .andExpect(header().string("Location", "/dashboard/"));
    }

    private static KeyPair generateEcKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair();
    }

    private static Map<String, Object> ecJwk(ECPublicKey key) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("x", toBase64UrlFixed(key.getW().getAffineX(), 32));
        jwk.put("y", toBase64UrlFixed(key.getW().getAffineY(), 32));
        return jwk;
    }

    private static String buildDpopProof(String htm, String htu, String token, KeyPair dpopKey) throws Exception {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("typ", "dpop+jwt");
        header.put("alg", "ES256");
        header.put("jwk", ecJwk((ECPublicKey) dpopKey.getPublic()));
        byte[] ath = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("htm", htm);
        claims.put("htu", htu);
        claims.put("iat", Instant.now().getEpochSecond());
        claims.put("ath", Base64.getUrlEncoder().withoutPadding().encodeToString(ath));

        ObjectMapper om = new ObjectMapper();
        String h = Base64.getUrlEncoder().withoutPadding().encodeToString(om.writeValueAsString(header).getBytes(StandardCharsets.UTF_8));
        String p = Base64.getUrlEncoder().withoutPadding().encodeToString(om.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8));
        String input = h + "." + p;
        Signature sig = Signature.getInstance("SHA256withECDSAinP1363Format");
        sig.initSign(dpopKey.getPrivate());
        sig.update(input.getBytes(StandardCharsets.UTF_8));
        return input + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sig.sign());
    }

    private static String toBase64UrlFixed(BigInteger val, int size) {
        byte[] raw = val.toByteArray();
        byte[] out = new byte[size];
        int start = 0;
        while (start < raw.length && raw[start] == 0) {
            start++;
        }
        int copyLen = Math.min(size, raw.length - start);
        System.arraycopy(raw, raw.length - copyLen, out, size - copyLen, copyLen);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
    }
}
