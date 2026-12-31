package com.masrufi.framework.domain.orchestration;

/**
 * Raised when an illegal BIAN Control Record transition is attempted on a product orchestration.
 */
public class ShariaOrchestrationStateException extends RuntimeException {

    public ShariaOrchestrationStateException(String message) {
        super(message);
    }
}
