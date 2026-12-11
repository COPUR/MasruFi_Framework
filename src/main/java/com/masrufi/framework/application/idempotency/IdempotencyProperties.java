package com.masrufi.framework.application.idempotency;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor externalized configuration for financial operation idempotency.
 */
@ConfigurationProperties(prefix = "masrufi.idempotency")
public class IdempotencyProperties {

    private int ttlHours = 24;
    private int maxKeyLength = 128;
    private String keyPattern = "^[a-zA-Z0-9._:-]{1,128}$";
    private boolean requireDurableStore = false;

    public int getTtlHours() {
        return ttlHours;
    }

    public void setTtlHours(int ttlHours) {
        if (ttlHours < 1 || ttlHours > 720) {
            throw new IllegalArgumentException("masrufi.idempotency.ttl-hours must be between 1 and 720");
        }
        this.ttlHours = ttlHours;
    }

    public int getMaxKeyLength() {
        return maxKeyLength;
    }

    public void setMaxKeyLength(int maxKeyLength) {
        if (maxKeyLength < 16 || maxKeyLength > 256) {
            throw new IllegalArgumentException("masrufi.idempotency.max-key-length must be between 16 and 256");
        }
        this.maxKeyLength = maxKeyLength;
    }

    public String getKeyPattern() {
        return keyPattern;
    }

    public void setKeyPattern(String keyPattern) {
        if (keyPattern == null || keyPattern.isBlank()) {
            throw new IllegalArgumentException("masrufi.idempotency.key-pattern must not be blank");
        }
        this.keyPattern = keyPattern;
    }

    public boolean isRequireDurableStore() {
        return requireDurableStore;
    }

    public void setRequireDurableStore(boolean requireDurableStore) {
        this.requireDurableStore = requireDurableStore;
    }
}
