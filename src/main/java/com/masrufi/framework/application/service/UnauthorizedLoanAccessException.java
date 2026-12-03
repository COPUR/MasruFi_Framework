package com.masrufi.framework.application.service;

/**
 * Thrown when an actor attempts to access or mutate a loan or payment outside their authorization scope.
 */
public class UnauthorizedLoanAccessException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String actorId;
    private final String resourceId;

    public UnauthorizedLoanAccessException(String actorId, String resourceId, String message) {
        super(message);
        this.actorId = actorId;
        this.resourceId = resourceId;
    }

    public String getActorId() {
        return actorId;
    }

    public String getResourceId() {
        return resourceId;
    }
}
