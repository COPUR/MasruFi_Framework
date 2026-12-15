package com.masrufi.framework.application.murabaha;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor configuration for Murabaha pre-signature markup amendment feature flag and Layer 1 I/O budget.
 */
@ConfigurationProperties(prefix = "masrufi.murabaha.markup-amendment")
public class MurabahaMarkupAmendmentProperties {

    private boolean enabled = true;
    private IoBudget ioBudget = new IoBudget();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public IoBudget getIoBudget() {
        return ioBudget;
    }

    public void setIoBudget(IoBudget ioBudget) {
        if (ioBudget == null) {
            throw new IllegalArgumentException("masrufi.murabaha.markup-amendment.io-budget must not be null");
        }
        this.ioBudget = ioBudget;
    }

    public static class IoBudget {

        private int maxDbQueries = 12;
        private long maxLatencyMs = 500L;

        public int getMaxDbQueries() {
            return maxDbQueries;
        }

        public void setMaxDbQueries(int maxDbQueries) {
            if (maxDbQueries < 1 || maxDbQueries > 100) {
                throw new IllegalArgumentException(
                    "masrufi.murabaha.markup-amendment.io-budget.max-db-queries must be 1..100"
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
                    "masrufi.murabaha.markup-amendment.io-budget.max-latency-ms must be 10..10000"
                );
            }
            this.maxLatencyMs = maxLatencyMs;
        }
    }
}
