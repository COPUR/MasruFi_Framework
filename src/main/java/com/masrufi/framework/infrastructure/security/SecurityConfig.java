package com.masrufi.framework.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.murabaha.MurabahaProblemDetails;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper objectMapper) throws Exception {
        Fapi2AuthenticationFilter fapiFilter = new Fapi2AuthenticationFilter(objectMapper);
        return http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/api/v1/msf/**").authenticated()
                .anyRequest().denyAll()
            )
            .exceptionHandling(eh -> eh
                .authenticationEntryPoint((request, response, authException) -> {
                    response.setStatus(HttpStatus.UNAUTHORIZED.value());
                    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                    objectMapper.writeValue(
                        response.getWriter(),
                        new MurabahaProblemDetails(
                            URI.create("https://problems.masrufi.example/msf/unauthorized"),
                            "Unauthorized",
                            HttpStatus.UNAUTHORIZED.value(),
                            "unauthorized",
                            "Authentication is required",
                            request.getRequestURI(),
                            request.getHeader("X-FAPI-Interaction-ID")
                        )
                    );
                })
                .accessDeniedHandler((request, response, accessDeniedException) -> {
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                    objectMapper.writeValue(
                        response.getWriter(),
                        new MurabahaProblemDetails(
                            URI.create("https://problems.masrufi.example/msf/forbidden"),
                            "Forbidden",
                            HttpStatus.FORBIDDEN.value(),
                            "forbidden",
                            "Actor lacks required role or authority",
                            request.getRequestURI(),
                            request.getHeader("X-FAPI-Interaction-ID")
                        )
                    );
                })
            )
            .addFilterBefore(fapiFilter, UsernamePasswordAuthenticationFilter.class)
            .build();
    }
}
