package com.masrufi.framework.application.murabaha;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor feature-flag configuration for the per-agent Murabaha kill switch (MSF-26).
 * Defaults to {@code false} to support instant rollback via {@code MSF_KILL_SWITCH_ENABLED}.
 */
@ConfigurationProperties(prefix = "masrufi.kill-switch")
public class KillSwitchProperties {

    private boolean enabled = false;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
