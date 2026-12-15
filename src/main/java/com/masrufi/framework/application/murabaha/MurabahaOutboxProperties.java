package com.masrufi.framework.application.murabaha;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor configuration for the Murabaha CloudEvents transactional outbox,
 * query row bounds, Kafka bridge toggle, and Layer 1 I/O budget.
 */
@ConfigurationProperties(prefix = "masrufi.outbox")
public class MurabahaOutboxProperties {

    private int queryLimit = 500;
    private Kafka kafka = new Kafka();
    private IoBudget ioBudget = new IoBudget();

    public int getQueryLimit() {
        return queryLimit;
    }

    public void setQueryLimit(int queryLimit) {
        if (queryLimit < 1 || queryLimit > 10_000) {
            throw new IllegalArgumentException("masrufi.outbox.query-limit must be 1..10000");
        }
        this.queryLimit = queryLimit;
    }

    public Kafka getKafka() {
        return kafka;
    }

    public void setKafka(Kafka kafka) {
        if (kafka == null) {
            throw new IllegalArgumentException("masrufi.outbox.kafka must not be null");
        }
        this.kafka = kafka;
    }

    public IoBudget getIoBudget() {
        return ioBudget;
    }

    public void setIoBudget(IoBudget ioBudget) {
        if (ioBudget == null) {
            throw new IllegalArgumentException("masrufi.outbox.io-budget must not be null");
        }
        this.ioBudget = ioBudget;
    }

    public static class Kafka {

        private boolean enabled = false;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class IoBudget {

        private int maxDbQueries = 10;
        private long maxLatencyMs = 500L;

        public int getMaxDbQueries() {
            return maxDbQueries;
        }

        public void setMaxDbQueries(int maxDbQueries) {
            if (maxDbQueries < 1 || maxDbQueries > 100) {
                throw new IllegalArgumentException("masrufi.outbox.io-budget.max-db-queries must be 1..100");
            }
            this.maxDbQueries = maxDbQueries;
        }

        public long getMaxLatencyMs() {
            return maxLatencyMs;
        }

        public void setMaxLatencyMs(long maxLatencyMs) {
            if (maxLatencyMs < 10L || maxLatencyMs > 10_000L) {
                throw new IllegalArgumentException("masrufi.outbox.io-budget.max-latency-ms must be 10..10000");
            }
            this.maxLatencyMs = maxLatencyMs;
        }
    }
}
