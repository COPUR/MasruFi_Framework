package com.masrufi.framework.application.service;

/**
 * Thrown when an X-Idempotency-Key is reused with conflicting payment parameters.
 */
public class IdempotencyConflictException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String idempotencyKey;

    public IdempotencyConflictException(String idempotencyKey, String message) {
        super(message);
        this.idempotencyKey = idempotencyKey;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }
}
