package com.masrufi.framework.domain.murabaha.journey;

/**
 * Thrown when an autonomous agent attempts to start a Murabaha financing case while its kill switch is engaged.
 */
public class AgentKillSwitchEngagedException extends RuntimeException {

    public AgentKillSwitchEngagedException(String message) {
        super(message);
    }
}
