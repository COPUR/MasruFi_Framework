package com.masrufi.framework.application.service;

/**
 * Thrown when loan or payment inputs fail FAPI 2.0, banking, or Sharia business rule validation.
 */
public class PaymentValidationException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public PaymentValidationException(String message) {
        super(message);
    }
}
