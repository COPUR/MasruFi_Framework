package com.masrufi.framework.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.murabaha.ProductFamilyBoundaryGuard;
import com.masrufi.framework.domain.murabaha.journey.ProductFamilyBoundaryViolationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Automatically enforces FAPI 2.0 banking response security headers ({@code Cache-Control: no-store},
 * {@code Pragma: no-cache}, {@code X-Content-Type-Options: nosniff}, {@code X-Frame-Options: DENY},
 * {@code Referrer-Policy: no-referrer}), guarantees {@code X-FAPI-Interaction-ID} correlation echo,
 * and enforces/declares the MSF product-family boundary header ({@code X-Masrufi-Product-Family}).
 */
@Component
public class Fapi2ResponseHeadersInterceptor implements HandlerInterceptor {

    private final ProductFamilyBoundaryGuard boundaryGuard;
    private final ObjectMapper objectMapper;

    public Fapi2ResponseHeadersInterceptor() {
        this((ProductFamilyBoundaryGuard) null, null);
    }

    @Autowired
    public Fapi2ResponseHeadersInterceptor(
        ObjectProvider<ProductFamilyBoundaryGuard> boundaryGuardProvider,
        ObjectProvider<ObjectMapper> objectMapperProvider
    ) {
        this(
            boundaryGuardProvider != null
                ? boundaryGuardProvider.getIfAvailable(ProductFamilyBoundaryGuard::new)
                : new ProductFamilyBoundaryGuard(),
            objectMapperProvider != null
                ? objectMapperProvider.getIfAvailable(ObjectMapper::new)
                : new ObjectMapper()
        );
    }

    public Fapi2ResponseHeadersInterceptor(
        ProductFamilyBoundaryGuard boundaryGuard,
        ObjectMapper objectMapper
    ) {
        this.boundaryGuard = boundaryGuard != null ? boundaryGuard : new ProductFamilyBoundaryGuard();
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    @Override
    public boolean preHandle(
        HttpServletRequest request,
        HttpServletResponse response,
        Object handler
    ) throws IOException {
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

        String fapiId = request.getHeader("X-FAPI-Interaction-ID");
        Fapi2SecurityContext.fromRequest(request)
            .map(Fapi2SecurityContext::interactionId)
            .filter(Fapi2ControllerSecurityInterceptor::isValidUuid)
            .ifPresent(id -> setHeaderIfAbsent(response, "X-FAPI-Interaction-ID", id));

        if (boundaryGuard.isEnabled()) {
            try {
                boundaryGuard.assertDeclaredFamilyAllowed(
                    request.getHeader(ProductFamilyBoundaryGuard.PRODUCT_FAMILY_HEADER),
                    request.getRequestURI()
                );
            } catch (ProductFamilyBoundaryViolationException ex) {
                Fapi2ControllerSecurityInterceptor.writeProblem(
                    objectMapper,
                    response,
                    HttpStatus.FORBIDDEN,
                    "product_family_boundary_violation",
                    "Forbidden",
                    ex.getMessage(),
                    request.getRequestURI(),
                    fapiId
                );
                return false;
            }
            setHeaderIfAbsent(
                response,
                ProductFamilyBoundaryGuard.PRODUCT_FAMILY_HEADER,
                boundaryGuard.familyCode()
            );
        }

        return true;
    }

    private static void setHeaderIfAbsent(HttpServletResponse response, String name, String value) {
        if (response.getHeader(name) == null) {
            response.setHeader(name, value);
        }
    }
}
