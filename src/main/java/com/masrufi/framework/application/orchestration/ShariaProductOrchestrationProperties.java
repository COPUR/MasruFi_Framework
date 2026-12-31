package com.masrufi.framework.application.orchestration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Twelve-Factor configuration properties for MSF-41 Sharia-compliant financial product orchestration.
 */
@Component
@ConfigurationProperties(prefix = "masrufi.product-orchestration")
public class ShariaProductOrchestrationProperties {

    private boolean enabled = true;
    private boolean requireApprovedRuleVersion = true;
    private IoBudget ioBudget = new IoBudget();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isRequireApprovedRuleVersion() {
        return requireApprovedRuleVersion;
    }

    public void setRequireApprovedRuleVersion(boolean requireApprovedRuleVersion) {
        this.requireApprovedRuleVersion = requireApprovedRuleVersion;
    }

    public IoBudget getIoBudget() {
        return ioBudget;
    }

    public void setIoBudget(IoBudget ioBudget) {
        this.ioBudget = ioBudget != null ? ioBudget : new IoBudget();
    }

    public static class IoBudget {
        private int maxDbQueries = 12;
        private long maxLatencyMs = 500L;

        public int getMaxDbQueries() {
            return maxDbQueries;
        }

        public void setMaxDbQueries(int maxDbQueries) {
            this.maxDbQueries = maxDbQueries;
        }

        public long getMaxLatencyMs() {
            return maxLatencyMs;
        }

        public void setMaxLatencyMs(long maxLatencyMs) {
            this.maxLatencyMs = maxLatencyMs;
        }
    }
}
