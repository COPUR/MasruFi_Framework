package com.masrufi.framework.infrastructure.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "masrufi.security.fapi2")
public class Fapi2SecurityProperties {

    private String issuer = "https://auth.masrufi.example";
    private String audience = "https://api.masrufi.example";
    private String publicKeysJson = "";
    private Duration clockSkew = Duration.ofSeconds(30);
    private Duration dpopMaxAge = Duration.ofMinutes(5);
    private int jtiCacheMaxEntries = 10_000;

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public String getAudience() {
        return audience;
    }

    public void setAudience(String audience) {
        this.audience = audience;
    }

    public String getPublicKeysJson() {
        return publicKeysJson;
    }

    public void setPublicKeysJson(String publicKeysJson) {
        this.publicKeysJson = publicKeysJson;
    }

    public Duration getClockSkew() {
        return clockSkew;
    }

    public void setClockSkew(Duration clockSkew) {
        this.clockSkew = clockSkew;
    }

    public Duration getDpopMaxAge() {
        return dpopMaxAge;
    }

    public void setDpopMaxAge(Duration dpopMaxAge) {
        this.dpopMaxAge = dpopMaxAge;
    }

    public int getJtiCacheMaxEntries() {
        return jtiCacheMaxEntries;
    }

    public void setJtiCacheMaxEntries(int jtiCacheMaxEntries) {
        this.jtiCacheMaxEntries = jtiCacheMaxEntries;
    }
}
