package com.masrufi.framework.infrastructure.security;

import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers the automatic FAPI 2.0 + RFC 9449 DPoP interceptor chain across all {@code /api/**}
 * endpoints in deterministic execution order:
 * <ol>
 *   <li>{@link Fapi2ControllerSecurityInterceptor} — fail-closed DPoP and FAPI request headers</li>
 *   <li>{@link Fapi2IdempotencyHeaderInterceptor} — mutating request idempotency header validation</li>
 *   <li>{@link Fapi2ResponseHeadersInterceptor} — banking response security and correlation headers</li>
 * </ol>
 */
@Configuration
public class Fapi2WebMvcConfig implements WebMvcConfigurer {

    private final Fapi2ControllerSecurityInterceptor securityInterceptor;
    private final Fapi2IdempotencyHeaderInterceptor idempotencyHeaderInterceptor;
    private final Fapi2ResponseHeadersInterceptor responseHeadersInterceptor;

    @Autowired
    public Fapi2WebMvcConfig(
        Fapi2ControllerSecurityInterceptor securityInterceptor,
        Fapi2IdempotencyHeaderInterceptor idempotencyHeaderInterceptor,
        Fapi2ResponseHeadersInterceptor responseHeadersInterceptor
    ) {
        this.securityInterceptor = Objects.requireNonNull(
            securityInterceptor,
            "securityInterceptor must not be null"
        );
        this.idempotencyHeaderInterceptor = Objects.requireNonNull(
            idempotencyHeaderInterceptor,
            "idempotencyHeaderInterceptor must not be null"
        );
        this.responseHeadersInterceptor = Objects.requireNonNull(
            responseHeadersInterceptor,
            "responseHeadersInterceptor must not be null"
        );
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(securityInterceptor).addPathPatterns("/api/**").order(1);
        registry.addInterceptor(idempotencyHeaderInterceptor).addPathPatterns("/api/**").order(2);
        registry.addInterceptor(responseHeadersInterceptor).addPathPatterns("/api/**").order(3);
    }
}
