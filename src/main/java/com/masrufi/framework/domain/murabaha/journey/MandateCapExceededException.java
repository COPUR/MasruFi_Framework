package com.masrufi.framework.domain.murabaha.journey;

/**
 * Thrown when a delegated agent request exceeds per-transaction or daily aggregate mandate caps.
 */
public class MandateCapExceededException extends MandateViolationException {

    public MandateCapExceededException(String message) {
        super(message);
    }
}
