package com.masrufi.framework.api.murabaha;

import java.net.URI;

/**
 * RFC 9457 Problem Details payload for application/problem+json error responses.
 */
public record MurabahaProblemDetails(
    URI type,
    String title,
    int status,
    String code,
    String detail,
    String instance,
    String fapiInteractionId
) {}
