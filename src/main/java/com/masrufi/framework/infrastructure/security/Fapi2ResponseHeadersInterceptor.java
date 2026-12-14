package com.masrufi.framework.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Automatically enforces FAPI 2.0 banking response security headers ({@code Cache-Control: no-store},
 * {@code Pragma: no-cache}, {@code X-Content-Type-Options: nosniff}, {@code X-Frame-Options: DENY},
 * {@code Referrer-Policy: no-referrer}) and guarantees {@code X-FAPI-Interaction-ID} correlation echo
 * before controller serialization commits the response.
 */
@Component
public class Fapi2ResponseHeadersInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(
        HttpServletRequest request,
        HttpServletResponse response,
        Object handler
    ) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        boolean enforced = Fapi2ControllerSecurityInterceptor.isApiPath(request.getRequestURI())
            || Fapi2ControllerSecurityInterceptor.hasAnnotation(handlerMethod, FAPISecured.class);
        if (!enforced) {
            return true;
        }

        setHeaderIfAbsent(response, "Cache-Control", "no-store");
        setHeaderIfAbsent(response, "Pragma", "no-cache");
        setHeaderIfAbsent(response, "X-Content-Type-Options", "nosniff");
        setHeaderIfAbsent(response, "X-Frame-Options", "DENY");
        setHeaderIfAbsent(response, "Referrer-Policy", "no-referrer");

        Fapi2SecurityContext.fromRequest(request)
            .map(Fapi2SecurityContext::interactionId)
            .filter(Fapi2ControllerSecurityInterceptor::isValidUuid)
            .ifPresent(id -> setHeaderIfAbsent(response, "X-FAPI-Interaction-ID", id));

        return true;
    }

    private static void setHeaderIfAbsent(HttpServletResponse response, String name, String value) {
        if (response.getHeader(name) == null) {
            response.setHeader(name, value);
        }
    }
}
