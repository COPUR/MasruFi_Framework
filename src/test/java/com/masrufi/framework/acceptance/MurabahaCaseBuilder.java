package com.masrufi.framework.acceptance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Fluent test-data builder using a fixed clock and deterministic identifiers for MSF Murabaha journeys.
 */
public final class MurabahaCaseBuilder {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock FIXED_CLOCK = Clock.fixed(MsfAcceptanceSpringConfig.FIXED_INSTANT, ZoneOffset.UTC);

    private String mandateId;
    private String customerId = "cust-msf-acc-01";
    private String assetName = "car";
    private long costPriceMinor = 10_000_000L;
    private long proposedMarkupMinor = 800_000L;
    private String currency = "AED";
    private int installmentCount = 24;
    private String shariaRuleVersion = "SB-MUR-2026.1";
    private String supplierRef = "sup-ae-901";
    private String assetAcquisitionRef = "acq-po-7788";
    private String humanSignerId = "human-signer-01";
    private String signatureReference = "pades-qes-9001";

    private MurabahaCaseBuilder() {}

    public static MurabahaCaseBuilder aMurabahaCase() {
        return new MurabahaCaseBuilder();
    }

    public MurabahaCaseBuilder mandateId(String mandateId) {
        this.mandateId = mandateId;
        return this;
    }

    public MurabahaCaseBuilder asset(String assetName) {
        this.assetName = assetName;
        return this;
    }

    public MurabahaCaseBuilder cost(String decimalAmount, String currency) {
        this.costPriceMinor = toMinor(decimalAmount);
        this.currency = currency;
        return this;
    }

    public MurabahaCaseBuilder markupMinor(long markupMinor) {
        this.proposedMarkupMinor = markupMinor;
        return this;
    }

    public MurabahaCaseBuilder installments(int installmentCount) {
        this.installmentCount = installmentCount;
        return this;
    }

    public MurabahaCaseBuilder shariaRuleVersion(String shariaRuleVersion) {
        this.shariaRuleVersion = shariaRuleVersion;
        return this;
    }

    public String buildCreateRequestJson() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mandateId", mandateId);
        body.put("customerId", customerId);
        body.put("assetCategory", resolveAssetCategory(assetName));
        body.put("assetDescription", assetName);
        body.put("supplierRef", supplierRef);
        body.put("costPriceMinor", costPriceMinor);
        body.put("proposedMarkupMinor", proposedMarkupMinor);
        body.put("currency", currency);
        body.put("installmentCount", installmentCount);
        body.put("shariaRuleVersion", shariaRuleVersion);
        return toJson(body);
    }

    public String buildScreenRequestJson() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mandateId", mandateId);
        body.put("supplierOwnershipVerified", true);
        body.put("fixedNonCompoundingPrice", true);
        return toJson(body);
    }

    public String buildContractRequestJson() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mandateId", mandateId);
        body.put("assetAcquisitionRef", assetAcquisitionRef);
        return toJson(body);
    }

    public String buildHumanSignRequestJson(boolean approved) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("humanSignerId", humanSignerId);
        body.put("signatureReference", signatureReference);
        body.put("approved", approved);
        return toJson(body);
    }

    public String buildScheduleRequestJson() {
        LocalDate firstDueDate = LocalDate.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC).plusMonths(1);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mandateId", mandateId);
        body.put("firstDueDate", firstDueDate.toString());
        return toJson(body);
    }

    public String buildCreateMandateJson(
        String agentId,
        long perTxCapMinor,
        long dailyCapMinor,
        String mandateCurrency
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("agentId", agentId);
        body.put("customerId", customerId);
        body.put("scopes", List.of(
            "msf:murabaha:request",
            "msf:murabaha:screen",
            "msf:murabaha:contract",
            "msf:murabaha:schedule"
        ));
        body.put("maxFinancingMinor", perTxCapMinor);
        body.put("dailyAggregateCapMinor", dailyCapMinor);
        body.put("currency", mandateCurrency);
        body.put("allowedAssetCategories", List.of("COMMODITY", "EQUIPMENT", "REAL_ESTATE", "VEHICLE"));
        body.put("expiresAt", FIXED_CLOCK.instant().plus(365, ChronoUnit.DAYS).toString());
        return toJson(body);
    }

    public static long toMinor(String decimalAmount) {
        return new BigDecimal(decimalAmount).movePointRight(2).longValueExact();
    }

    public static String resolveAssetCategory(String assetName) {
        String lower = assetName == null ? "" : assetName.toLowerCase();
        if (lower.contains("car") || lower.contains("vehicle")) {
            return "VEHICLE";
        }
        return "COMMODITY";
    }

    public static String resolveRuleVersion(String rawVersion, String state) {
        if ("2026.1".equals(rawVersion) && "APPROVED".equalsIgnoreCase(state)) {
            return "SB-MUR-2026.1";
        }
        if ("2025.0".equals(rawVersion) && "DRAFT".equalsIgnoreCase(state)) {
            return "SB-MUR-2025.0-DRAFT";
        }
        return rawVersion.startsWith("SB-MUR-") ? rawVersion : "SB-MUR-" + rawVersion;
    }

    public static String buildJwt(String subject, String role) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(
            ("{\"sub\":\"" + subject + "\",\"roles\":[\"" + role + "\"]}").getBytes(StandardCharsets.UTF_8)
        );
        return header + "." + payload + ".acc-test-sig";
    }

    public static String buildDpop(String htm, String htu) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"typ\":\"dpop+jwt\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(
            ("{\"jti\":\"" + UUID.randomUUID() + "\",\"htm\":\"" + htm + "\",\"htu\":\"" + htu + "\"}")
                .getBytes(StandardCharsets.UTF_8)
        );
        return header + "." + payload + ".acc-dpop";
    }

    private static String toJson(Map<String, Object> body) {
        try {
            return MAPPER.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize acceptance test payload", ex);
        }
    }
}
