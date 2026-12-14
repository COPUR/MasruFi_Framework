package com.masrufi.framework.application.murabaha;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor configuration for the per-agent Murabaha kill switch and its Layer 1 I/O budget.
 */
@ConfigurationProperties(prefix = "masrufi.kill-switch")
public class AgentKillSwitchProperties {

    private boolean enabled = false;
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
            throw new IllegalArgumentException("masrufi.kill-switch.io-budget must not be null");
        }
        this.ioBudget = ioBudget;
    }

    public static class IoBudget {

        private int maxDbQueries = 10;
        private long maxLatencyMs = 500L;

        public int getMaxDbQueries() {
            return maxDbQueries;
        }

        public void setMaxDbQueries(int maxDbQueries) {
            if (maxDbQueries < 1 || maxDbQueries > 100) {
                throw new IllegalArgumentException("masrufi.kill-switch.io-budget.max-db-queries must be 1..100");
            }
            this.maxDbQueries = maxDbQueries;
        }

        public long getMaxLatencyMs() {
            return maxLatencyMs;
        }

        public void setMaxLatencyMs(long maxLatencyMs) {
            if (maxLatencyMs < 10L || maxLatencyMs > 10_000L) {
                throw new IllegalArgumentException("masrufi.kill-switch.io-budget.max-latency-ms must be 10..10000");
            }
            this.maxLatencyMs = maxLatencyMs;
        }
    }
}
