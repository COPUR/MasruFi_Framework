package com.masrufi.framework.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.murabaha.MurabahaProblemDetails;
import java.net.URI;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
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
@EnableConfigurationProperties({Fapi2SecurityProperties.class, LocalOidcProperties.class})
public class SecurityConfig {

    @Bean
    public Fapi2JwsVerifier fapi2JwsVerifier(
        ObjectMapper objectMapper,
        Fapi2SecurityProperties properties,
        ObjectProvider<LocalOidcIssuerService> localIssuerProvider,
        @Autowired(required = false) Clock clock
    ) {
        LocalOidcIssuerService localIssuer = localIssuerProvider != null ? localIssuerProvider.getIfAvailable() : null;
        return new Fapi2JwsVerifier(
            objectMapper,
            properties,
            clock != null ? clock : Clock.systemUTC(),
            localIssuer != null ? localIssuer.getTrustedPublicKeys() : java.util.Map.of()
        );
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
        HttpSecurity http,
        ObjectMapper objectMapper,
        Fapi2JwsVerifier fapi2JwsVerifier
    ) throws Exception {
        Fapi2AuthenticationFilter fapiFilter = new Fapi2AuthenticationFilter(objectMapper, fapi2JwsVerifier);
        return http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/", "/dashboard", "/dashboard/", "/dashboard/**").permitAll()
                .requestMatchers(HttpMethod.HEAD, "/", "/dashboard", "/dashboard/", "/dashboard/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/.well-known/openid-configuration", "/jwks.json").permitAll()
                .requestMatchers(HttpMethod.POST, "/oauth/token").permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/api/v1/msf/**", "/api/v1/ai/**", "/api/v1/loans", "/api/v1/loans/**")
                .authenticated()
                .anyRequest().denyAll()
            )
            .exceptionHandling(eh -> eh
                .authenticationEntryPoint((request, response, authException) -> {
                    String fapiId = request.getHeader("X-FAPI-Interaction-ID");
                    response.setStatus(HttpStatus.UNAUTHORIZED.value());
                    if (Fapi2ControllerSecurityInterceptor.isValidUuid(fapiId)) {
                        response.setHeader("X-FAPI-Interaction-ID", fapiId);
                    }
                    response.setHeader("WWW-Authenticate", "DPoP");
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
                            fapiId
                        )
                    );
                })
                .accessDeniedHandler((request, response, accessDeniedException) -> {
                    String fapiId = request.getHeader("X-FAPI-Interaction-ID");
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    if (Fapi2ControllerSecurityInterceptor.isValidUuid(fapiId)) {
                        response.setHeader("X-FAPI-Interaction-ID", fapiId);
                    }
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
                            fapiId
                        )
                    );
                })
            )
            .addFilterBefore(fapiFilter, UsernamePasswordAuthenticationFilter.class)
            .build();
    }
}
