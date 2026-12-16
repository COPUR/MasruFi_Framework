package com.masrufi.framework.application.murabaha;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor configuration for bounded in-memory AsyncAPI 3.0 event schema validation and
 * OpenAPI 3.1.0 backward-compatibility governance checks (MSF-32).
 */
@ConfigurationProperties(prefix = "masrufi.contracts.compatibility")
public class ContractCompatibilityProperties {

    private boolean enabled = true;
    private String baselinePath = "docs/contracts/openapi/baselines/msf-murabaha-v1-baseline.yaml";
    private String asyncapiPath = "docs/contracts/asyncapi/msf-murabaha-events-v1.yaml";
    private int maxSpecBytes = 1_048_576;
    private IoBudget ioBudget = new IoBudget();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaselinePath() {
        return baselinePath;
    }

    public void setBaselinePath(String baselinePath) {
        this.baselinePath = requireNonBlank(baselinePath, "masrufi.contracts.compatibility.baseline-path");
    }

    public String getAsyncapiPath() {
        return asyncapiPath;
    }

    public void setAsyncapiPath(String asyncapiPath) {
        this.asyncapiPath = requireNonBlank(asyncapiPath, "masrufi.contracts.compatibility.asyncapi-path");
    }

    public int getMaxSpecBytes() {
        return maxSpecBytes;
    }

    public void setMaxSpecBytes(int maxSpecBytes) {
        if (maxSpecBytes < 1024 || maxSpecBytes > 10_485_760) {
            throw new IllegalArgumentException(
                "masrufi.contracts.compatibility.max-spec-bytes must be 1024..10485760"
            );
        }
        this.maxSpecBytes = maxSpecBytes;
    }

    public IoBudget getIoBudget() {
        return ioBudget;
    }

    public void setIoBudget(IoBudget ioBudget) {
        if (ioBudget == null) {
            throw new IllegalArgumentException("masrufi.contracts.compatibility.io-budget must not be null");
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

        private long maxLatencyMs = 500L;

        public long getMaxLatencyMs() {
            return maxLatencyMs;
        }

        public void setMaxLatencyMs(long maxLatencyMs) {
            if (maxLatencyMs < 10L || maxLatencyMs > 10_000L) {
                throw new IllegalArgumentException(
                    "masrufi.contracts.compatibility.io-budget.max-latency-ms must be 10..10000"
                );
            }
            this.maxLatencyMs = maxLatencyMs;
        }
    }
}
