package com.masrufi.framework.api.murabaha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.AgentKillSwitchRepositoryPort;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.math.BigInteger;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Layer 1 versioned-config I/O budget verification for {@code POST /api/v1/msf/murabaha/requests}
 * with per-agent kill-switch lookup enabled (MSF-26).
 */
@SpringBootTest(properties = {
    "masrufi.kill-switch.enabled=true",
    "spring.jpa.properties.hibernate.generate_statistics=true"
})
@AutoConfigureMockMvc
class MurabahaRequestIoBudgetTest {

    private static final String BUDGET_RESOURCE = "src/test/resources/budgets/msf-murabaha-request-io-budget.json";
    private static final String TEST_KID = "io-budget-rsa-1";
    private static final String ISSUER = "https://auth.masrufi.example";
    private static final String AUDIENCE = "https://api.masrufi.example";
    private static final String BASE_HOST = "http://localhost";
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private static final KeyPair ISSUER_KEY = generateRsaKeyPair();
    private static final KeyPair AGENT_DPOP_KEY = generateEcKeyPair();
    private static final KeyPair AUDITOR_DPOP_KEY = generateEcKeyPair();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @MockitoSpyBean
    private AgentKillSwitchRepositoryPort killSwitchRepository;

    private final ObjectMapper jsonMapper = new ObjectMapper();

    @DynamicPropertySource
    static void configureFapi2(DynamicPropertyRegistry registry) {
        registry.add("masrufi.security.fapi2.issuer", () -> ISSUER);
        registry.add("masrufi.security.fapi2.audience", () -> AUDIENCE);
        registry.add("masrufi.security.fapi2.public-keys-json", MurabahaRequestIoBudgetTest::issuerJwksJson);
    }

    @Test
    void postMurabahaRequestAndKillSwitchLookupStayWithinVersionedIoBudget() throws Exception {
        JsonNode budgetDoc = jsonMapper.readTree(Files.readString(Path.of(BUDGET_RESOURCE)));
        assertEquals("1.0", budgetDoc.path("schemaVersion").asText());
        assertEquals("2026.1", budgetDoc.path("budgetVersion").asText());
        assertEquals("POST /api/v1/msf/murabaha/requests", budgetDoc.path("operation").asText());

        IoBudgetProfile disengagedBudget = IoBudgetProfile.from(budgetDoc.path("profiles").path("killSwitchDisengaged"));
        IoBudgetProfile engagedBudget = IoBudgetProfile.from(budgetDoc.path("profiles").path("killSwitchEngaged"));

        String agentId = "agent-budget-01";
        String agentToken = buildSignedJwt(agentId, List.of("MSF_AGENT"), AGENT_DPOP_KEY);
        String auditorToken = buildSignedJwt("auditor-budget-01", List.of("SHARIA_AUDITOR"), AUDITOR_DPOP_KEY);
        String mandateId = createMandate(agentId, "cust-budget-01", agentToken);

        String reqPath = "/api/v1/msf/murabaha/requests";
        // Warm-up request (JIT, Hibernate query plan cache, Jackson serializers)
        mockMvc.perform(post(reqPath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + agentToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + reqPath, agentToken, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "budget-warmup-" + UUID.randomUUID())
                .header("traceparent", TRACEPARENT)
                .content(murabahaRequestJson(mandateId, "cust-budget-01")))
            .andExpect(status().isCreated());

        // --- Profile 1: Kill switch disengaged (happy path) ---
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();
        clearInvocations(killSwitchRepository);

        Set<Path> workspaceFilesBefore = snapshotRootFiles();
        AtomicInteger outboundNetworkCalls = new AtomicInteger();
        ProxySelector previousSelector = ProxySelector.getDefault();
        ProxySelector.setDefault(countingProxySelector(outboundNetworkCalls));
        long startNanos;
        long elapsedMs;
        try {
            startNanos = System.nanoTime();
            mockMvc.perform(post(reqPath)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + agentToken)
                    .header("DPoP", buildDpopProof("POST", BASE_HOST + reqPath, agentToken, AGENT_DPOP_KEY))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header("Idempotency-Key", "budget-open-" + UUID.randomUUID())
                    .header("traceparent", TRACEPARENT)
                    .content(murabahaRequestJson(mandateId, "cust-budget-01")))
                .andExpect(status().isCreated());
            elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        } finally {
            ProxySelector.setDefault(previousSelector);
        }

        long disengagedStatements = stats.getPrepareStatementCount();
        long disengagedFsMutations = countFilesystemMutations(workspaceFilesBefore, snapshotRootFiles());
        verify(killSwitchRepository, times(disengagedBudget.maxKillSwitchLookupQueries())).isEngaged(agentId);
        assertTrue(
            disengagedStatements > 0 && disengagedStatements <= disengagedBudget.maxDbStatements(),
            "Disengaged DB statements " + disengagedStatements + " exceeded budget " + disengagedBudget.maxDbStatements()
        );
        assertEquals(disengagedBudget.maxFilesystemCalls(), disengagedFsMutations, "Expected 0 filesystem mutations");
        assertEquals(disengagedBudget.maxOutboundNetworkCalls(), outboundNetworkCalls.get(), "Expected 0 outbound network calls");
        assertTrue(
            elapsedMs <= disengagedBudget.maxLatencyMs(),
            "Disengaged latency " + elapsedMs + "ms exceeded budget " + disengagedBudget.maxLatencyMs() + "ms"
        );

        // Engage kill switch for Profile 2
        String engagePath = "/api/v1/msf/agents/" + agentId + "/kill-switch/engage";
        mockMvc.perform(post(engagePath)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + auditorToken)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + engagePath, auditorToken, AUDITOR_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "budget-eng-" + UUID.randomUUID())
                .content("{\"reason\":\"I/O budget engaged-path test\"}"))
            .andExpect(status().isOk());

        // --- Profile 2: Kill switch engaged (fast-reject path) ---
        stats.clear();
        clearInvocations(killSwitchRepository);
        Set<Path> workspaceFilesBeforeEngaged = snapshotRootFiles();
        outboundNetworkCalls.set(0);
        ProxySelector.setDefault(countingProxySelector(outboundNetworkCalls));
        long engagedElapsedMs;
        try {
            long t0 = System.nanoTime();
            mockMvc.perform(post(reqPath)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + agentToken)
                    .header("DPoP", buildDpopProof("POST", BASE_HOST + reqPath, agentToken, AGENT_DPOP_KEY))
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .header("Idempotency-Key", "budget-killed-" + UUID.randomUUID())
                    .header("traceparent", TRACEPARENT)
                    .content(murabahaRequestJson(mandateId, "cust-budget-01")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
            engagedElapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        } finally {
            ProxySelector.setDefault(previousSelector);
        }

        long engagedStatements = stats.getPrepareStatementCount();
        long engagedFsMutations = countFilesystemMutations(workspaceFilesBeforeEngaged, snapshotRootFiles());
        verify(killSwitchRepository, times(engagedBudget.maxKillSwitchLookupQueries())).isEngaged(agentId);
        assertTrue(
            engagedStatements > 0 && engagedStatements <= engagedBudget.maxDbStatements(),
            "Engaged DB statements " + engagedStatements + " exceeded budget " + engagedBudget.maxDbStatements()
        );
        assertTrue(
            engagedStatements < disengagedStatements,
            "Engaged fast-reject (" + engagedStatements + ") must issue fewer DB statements than happy path (" + disengagedStatements + ")"
        );
        assertEquals(engagedBudget.maxFilesystemCalls(), engagedFsMutations, "Expected 0 filesystem mutations");
        assertEquals(engagedBudget.maxOutboundNetworkCalls(), outboundNetworkCalls.get(), "Expected 0 outbound network calls");
        assertTrue(
            engagedElapsedMs <= engagedBudget.maxLatencyMs(),
            "Engaged latency " + engagedElapsedMs + "ms exceeded budget " + engagedBudget.maxLatencyMs() + "ms"
        );
    }

    private record IoBudgetProfile(
        long maxDbStatements,
        int maxKillSwitchLookupQueries,
        long maxFilesystemCalls,
        int maxOutboundNetworkCalls,
        long maxLatencyMs
    ) {
        static IoBudgetProfile from(JsonNode node) {
            return new IoBudgetProfile(
                node.path("maxDbStatements").asLong(),
                node.path("maxKillSwitchLookupQueries").asInt(),
                node.path("maxFilesystemCalls").asLong(),
                node.path("maxOutboundNetworkCalls").asInt(),
                node.path("maxLatencyMs").asLong()
            );
        }
    }

    private static ProxySelector countingProxySelector(AtomicInteger counter) {
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                counter.incrementAndGet();
                return List.of(Proxy.NO_PROXY);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {}
        };
    }

    private static Set<Path> snapshotRootFiles() throws IOException {
        try (Stream<Path> stream = Files.list(Path.of("."))) {
            return stream.collect(Collectors.toSet());
        }
    }

    private static long countFilesystemMutations(Set<Path> before, Set<Path> after) {
        long added = after.stream().filter(p -> !before.contains(p)).count();
        long removed = before.stream().filter(p -> !after.contains(p)).count();
        return added + removed;
    }

    private String createMandate(String agentId, String customerId, String token) throws Exception {
        String path = "/api/v1/msf/mandates";
        String body = """
            {
              "agentId": "%s",
              "customerId": "%s",
              "scopes": ["msf:murabaha:request"],
              "maxFinancingMinor": 50000000,
              "dailyAggregateCapMinor": 200000000,
              "currency": "AED",
              "allowedAssetCategories": ["VEHICLE"],
              "expiresAt": "2028-12-31T23:59:59Z"
            }
            """.formatted(agentId, customerId);
        MvcResult result = mockMvc.perform(post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .header("DPoP", buildDpopProof("POST", BASE_HOST + path, token, AGENT_DPOP_KEY))
                .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", "mnd-budget-" + UUID.randomUUID())
                .content(body))
            .andExpect(status().isCreated())
            .andReturn();
        return jsonMapper.readTree(result.getResponse().getContentAsString()).path("mandateId").asText();
    }

    private static String murabahaRequestJson(String mandateId, String customerId) {
        return """
            {
              "mandateId": "%s",
              "customerId": "%s",
              "assetCategory": "VEHICLE",
              "assetDescription": "Fleet Sedan",
              "supplierRef": "sup-ae-303",
              "costPriceMinor": 10000000,
              "proposedMarkupMinor": 800000,
              "currency": "AED",
              "installmentCount": 24,
              "shariaRuleVersion": "SB-MUR-2026.1"
            }
            """.formatted(mandateId, customerId);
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
