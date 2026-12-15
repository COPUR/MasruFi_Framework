package com.masrufi.framework.application.murabaha;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor configuration for the MSF product-family boundary guardrail, kill-switch flag,
 * and Layer 1 I/O budget.
 */
@ConfigurationProperties(prefix = "masrufi.product-family-boundary")
public class ProductFamilyBoundaryProperties {

    private boolean enabled = true;
    private String familyCode = "MSF";
    private String allowedTopic = MurabahaJourneyService.TOPIC_ISLAMIC_EVENTS;
    private String allowedCeTypePrefix = "evt.msf.";
    private String allowedCeSourcePrefix = "urn:masrufi:msf:";
    private String allowedApiPrefix = "/api/v1/msf";
    private List<String> allowedOutboundHosts = List.of();
    private IoBudget ioBudget = new IoBudget();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getFamilyCode() {
        return familyCode;
    }

    public void setFamilyCode(String familyCode) {
        this.familyCode = requireNonBlank(familyCode, "masrufi.product-family-boundary.family-code");
    }

    public String getAllowedTopic() {
        return allowedTopic;
    }

    public void setAllowedTopic(String allowedTopic) {
        this.allowedTopic = requireNonBlank(allowedTopic, "masrufi.product-family-boundary.allowed-topic");
    }

    public String getAllowedCeTypePrefix() {
        return allowedCeTypePrefix;
    }

    public void setAllowedCeTypePrefix(String allowedCeTypePrefix) {
        this.allowedCeTypePrefix = requireNonBlank(
            allowedCeTypePrefix,
            "masrufi.product-family-boundary.allowed-ce-type-prefix"
        );
    }

    public String getAllowedCeSourcePrefix() {
        return allowedCeSourcePrefix;
    }

    public void setAllowedCeSourcePrefix(String allowedCeSourcePrefix) {
        this.allowedCeSourcePrefix = requireNonBlank(
            allowedCeSourcePrefix,
            "masrufi.product-family-boundary.allowed-ce-source-prefix"
        );
    }

    public String getAllowedApiPrefix() {
        return allowedApiPrefix;
    }

    public void setAllowedApiPrefix(String allowedApiPrefix) {
        String normalized = requireNonBlank(allowedApiPrefix, "masrufi.product-family-boundary.allowed-api-prefix");
        if (!normalized.startsWith("/")) {
            throw new IllegalArgumentException("masrufi.product-family-boundary.allowed-api-prefix must start with /");
        }
        this.allowedApiPrefix = normalized;
    }

    public List<String> getAllowedOutboundHosts() {
        return allowedOutboundHosts;
    }

    public void setAllowedOutboundHosts(List<String> allowedOutboundHosts) {
        if (allowedOutboundHosts == null) {
            throw new IllegalArgumentException("masrufi.product-family-boundary.allowed-outbound-hosts must not be null");
        }
        List<String> normalized = new ArrayList<>(allowedOutboundHosts.size());
        for (String host : allowedOutboundHosts) {
            String trimmed = requireNonBlank(host, "masrufi.product-family-boundary.allowed-outbound-hosts[]");
            normalized.add(trimmed.toLowerCase(Locale.ROOT));
        }
        this.allowedOutboundHosts = List.copyOf(normalized);
    }

    public IoBudget getIoBudget() {
        return ioBudget;
    }

    public void setIoBudget(IoBudget ioBudget) {
        if (ioBudget == null) {
            throw new IllegalArgumentException("masrufi.product-family-boundary.io-budget must not be null");
        }
        this.ioBudget = ioBudget;
    }

    private static String requireNonBlank(String value, String propertyName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(propertyName + " must not be blank");
        }
        return value.trim();
    }

    public static class IoBudget {

        private int maxDbQueries = 10;
        private long maxLatencyMs = 500L;

        public int getMaxDbQueries() {
            return maxDbQueries;
        }

        public void setMaxDbQueries(int maxDbQueries) {
            if (maxDbQueries < 1 || maxDbQueries > 100) {
                throw new IllegalArgumentException(
                    "masrufi.product-family-boundary.io-budget.max-db-queries must be 1..100"
                );
            }
            this.maxDbQueries = maxDbQueries;
        }

        public long getMaxLatencyMs() {
            return maxLatencyMs;
        }

        public void setMaxLatencyMs(long maxLatencyMs) {
            if (maxLatencyMs < 10L || maxLatencyMs > 10_000L) {
                throw new IllegalArgumentException(
                    "masrufi.product-family-boundary.io-budget.max-latency-ms must be 10..10000"
                );
            }
            this.maxLatencyMs = maxLatencyMs;
        }
    }
}
