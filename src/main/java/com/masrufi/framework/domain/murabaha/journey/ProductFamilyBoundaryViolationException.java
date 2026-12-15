package com.masrufi.framework.domain.murabaha.journey;

/**
 * Raised fail-closed when an inbound request, outbound call, API mapping, or event attempts to
 * cross the MSF product-family boundary.
 */
public class ProductFamilyBoundaryViolationException extends RuntimeException {

    private final String vector;

    public ProductFamilyBoundaryViolationException(String vector, String message) {
        super(message);
        this.vector = vector == null || vector.isBlank() ? "unknown" : vector;
    }

    public String getVector() {
        return vector;
    }
}
