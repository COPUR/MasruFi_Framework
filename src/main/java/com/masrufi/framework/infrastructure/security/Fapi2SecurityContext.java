package com.masrufi.framework.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;

/**
 * Immutable FAPI 2.0 security validation context attached to the current HTTP request
 * after automatic interceptor checks succeed.
 */
public record Fapi2SecurityContext(
    String interactionId,
    String authDate,
    String customerIpAddress,
    String idempotencyKey,
    String actorId,
    boolean dpopBound
) {

    public static final String REQUEST_ATTRIBUTE = "com.masrufi.framework.security.fapi2.context";

    public Fapi2SecurityContext withIdempotencyKey(String validatedIdempotencyKey) {
        return new Fapi2SecurityContext(
            interactionId,
            authDate,
            customerIpAddress,
            validatedIdempotencyKey,
            actorId,
            dpopBound
        );
    }

    public static Optional<Fapi2SecurityContext> fromRequest(HttpServletRequest request) {
        if (request == null) {
            return Optional.empty();
        }
        Object attr = request.getAttribute(REQUEST_ATTRIBUTE);
        if (attr instanceof Fapi2SecurityContext context) {
            return Optional.of(context);
        }
        return Optional.empty();
    }
}
