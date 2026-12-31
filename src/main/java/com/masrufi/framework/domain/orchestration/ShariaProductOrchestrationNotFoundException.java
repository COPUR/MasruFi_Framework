package com.masrufi.framework.domain.orchestration;

/**
 * Raised when a Sharia product orchestration Control Record cannot be located.
 */
public class ShariaProductOrchestrationNotFoundException extends RuntimeException {

    public ShariaProductOrchestrationNotFoundException(String orchestrationId) {
        super("Sharia product orchestration not found: " + orchestrationId);
    }
}
