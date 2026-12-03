package com.masrufi.framework.application.service;

/**
 * Thrown when a requested loan cannot be found in persistence.
 */
public class LoanNotFoundException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String loanId;

    public LoanNotFoundException(String loanId) {
        super("Loan not found: " + loanId);
        this.loanId = loanId;
    }

    public String getLoanId() {
        return loanId;
    }
}
