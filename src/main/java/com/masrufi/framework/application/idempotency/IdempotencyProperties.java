package com.masrufi.framework.application.idempotency;

import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor externalized configuration for financial operation idempotency.
 */
@ConfigurationProperties(prefix = "masrufi.idempotency")
public class IdempotencyProperties {

    public static final int DEFAULT_TTL_HOURS = 24;
    public static final int DEFAULT_MAX_KEY_LENGTH = 128;
    public static final int DEFAULT_MAX_IN_MEMORY_ENTRIES = 10_000;

    private int ttlHours = DEFAULT_TTL_HOURS;
    private int maxKeyLength = DEFAULT_MAX_KEY_LENGTH;
    private int maxInMemoryEntries = DEFAULT_MAX_IN_MEMORY_ENTRIES;
    private String keyPattern = "^[a-zA-Z0-9._:-]{1,128}$";
    private boolean requireDurableStore = true;

    public int getTtlHours() {
        return ttlHours;
    }

    public Duration getTtlDuration() {
        return Duration.ofHours(ttlHours);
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
        if (maxKeyLength < 16 || maxKeyLength > 128) {
            throw new IllegalArgumentException("masrufi.idempotency.max-key-length must be between 16 and 128");
        }
        this.maxKeyLength = maxKeyLength;
    }

    public int getMaxInMemoryEntries() {
        return maxInMemoryEntries;
    }

    public void setMaxInMemoryEntries(int maxInMemoryEntries) {
        if (maxInMemoryEntries < 100 || maxInMemoryEntries > 100_000) {
            throw new IllegalArgumentException(
                "masrufi.idempotency.max-in-memory-entries must be between 100 and 100000"
            );
        }
        this.maxInMemoryEntries = maxInMemoryEntries;
    }

    public String getKeyPattern() {
        return keyPattern;
    }

    public void setKeyPattern(String keyPattern) {
        if (keyPattern == null || keyPattern.isBlank()) {
            throw new IllegalArgumentException("masrufi.idempotency.key-pattern must not be blank");
        }
        Pattern.compile(keyPattern);
        this.keyPattern = keyPattern;
    }

    public boolean isRequireDurableStore() {
        return requireDurableStore;
    }

    public void setRequireDurableStore(boolean requireDurableStore) {
        this.requireDurableStore = requireDurableStore;
    }
}
