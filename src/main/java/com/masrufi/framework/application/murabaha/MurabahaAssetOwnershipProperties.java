package com.masrufi.framework.application.murabaha;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor configuration for financier asset ownership verification prior to Murabaha
 * contract preparation (MSF-30, bay' ma la yamlik prevention) and Layer 1 I/O budget.
 */
@ConfigurationProperties(prefix = "masrufi.murabaha.asset-ownership")
public class MurabahaAssetOwnershipProperties {

    private boolean enabled = true;
    private boolean requirePriorStep = false;
    private IoBudget ioBudget = new IoBudget();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isRequirePriorStep() {
        return requirePriorStep;
    }

    public void setRequirePriorStep(boolean requirePriorStep) {
        this.requirePriorStep = requirePriorStep;
    }

    public IoBudget getIoBudget() {
        return ioBudget;
    }

    public void setIoBudget(IoBudget ioBudget) {
        if (ioBudget == null) {
            throw new IllegalArgumentException("masrufi.murabaha.asset-ownership.io-budget must not be null");
        }
        this.ioBudget = ioBudget;
    }

    public static class IoBudget {

        private int maxDbQueries = 14;
        private long maxLatencyMs = 500L;

        public int getMaxDbQueries() {
            return maxDbQueries;
        }

        public void setMaxDbQueries(int maxDbQueries) {
            if (maxDbQueries < 1 || maxDbQueries > 100) {
                throw new IllegalArgumentException(
                    "masrufi.murabaha.asset-ownership.io-budget.max-db-queries must be 1..100"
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
                    "masrufi.murabaha.asset-ownership.io-budget.max-latency-ms must be 10..10000"
                );
            }
            this.maxLatencyMs = maxLatencyMs;
        }
    }
}
