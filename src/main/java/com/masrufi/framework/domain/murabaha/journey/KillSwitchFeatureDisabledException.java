package com.masrufi.framework.domain.murabaha.journey;

/**
 * Thrown when kill-switch management endpoints are invoked while MSF_KILL_SWITCH_ENABLED is false.
 */
public class KillSwitchFeatureDisabledException extends RuntimeException {

    public KillSwitchFeatureDisabledException(String message) {
        super(message);
    }
}
