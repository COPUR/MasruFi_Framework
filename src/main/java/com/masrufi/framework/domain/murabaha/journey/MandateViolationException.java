package com.masrufi.framework.domain.murabaha.journey;

public class MandateViolationException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public MandateViolationException(String message) {
        super(message);
    }
}
