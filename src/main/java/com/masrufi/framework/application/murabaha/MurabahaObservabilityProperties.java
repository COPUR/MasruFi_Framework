package com.masrufi.framework.application.murabaha;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor configuration and Layer 1/3 controls for MSF Murabaha audit-trace
 * attribution and secret redaction (MSF-33).
 */
@ConfigurationProperties(prefix = "masrufi.murabaha.observability")
public class MurabahaObservabilityProperties {

    private boolean enabled = true;
    private boolean redactSecrets = true;
    private IoBudget ioBudget = new IoBudget();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isRedactSecrets() {
        return redactSecrets;
    }

    public void setRedactSecrets(boolean redactSecrets) {
        this.redactSecrets = redactSecrets;
    }

    public IoBudget getIoBudget() {
        return ioBudget;
    }

    public void setIoBudget(IoBudget ioBudget) {
        if (ioBudget == null) {
            throw new IllegalArgumentException("ioBudget must not be null");
        }
        this.ioBudget = ioBudget;
    }

    public static final class IoBudget {

        private int maxDbQueries = 12;
        private long maxLatencyMs = 500L;

        public int getMaxDbQueries() {
            return maxDbQueries;
        }

        public void setMaxDbQueries(int maxDbQueries) {
            if (maxDbQueries < 1 || maxDbQueries > 50) {
                throw new IllegalArgumentException("maxDbQueries must be between 1 and 50");
            }
            this.maxDbQueries = maxDbQueries;
        }

        public long getMaxLatencyMs() {
            return maxLatencyMs;
        }

        public void setMaxLatencyMs(long maxLatencyMs) {
            if (maxLatencyMs < 10L || maxLatencyMs > 10_000L) {
                throw new IllegalArgumentException("maxLatencyMs must be between 10 and 10000 ms");
            }
            this.maxLatencyMs = maxLatencyMs;
        }
    }
}
