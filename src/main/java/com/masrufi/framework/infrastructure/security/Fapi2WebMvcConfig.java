package com.masrufi.framework.infrastructure.security;

import java.util.Objects;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class Fapi2WebMvcConfig implements WebMvcConfigurer {

    private final Fapi2ControllerSecurityInterceptor securityInterceptor;

    public Fapi2WebMvcConfig(Fapi2ControllerSecurityInterceptor securityInterceptor) {
        this.securityInterceptor = Objects.requireNonNull(
            securityInterceptor,
            "securityInterceptor must not be null"
        );
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(securityInterceptor).addPathPatterns("/api/**");
    }
}
