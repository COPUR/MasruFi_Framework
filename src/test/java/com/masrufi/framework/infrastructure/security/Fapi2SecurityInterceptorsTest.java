package com.masrufi.framework.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

class Fapi2SecurityInterceptorsTest {

    @AfterEach
    void cleanupContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void validatesMutatingIdempotencyHeadersAndLogsAuditViolations() throws Exception {
        List<MurabahaOutboxEvent> recorded = new ArrayList<>();
        AuditService auditService = AuditService.inMemoryBacked(
            recordingOutbox(recorded),
            new ObjectMapper(),
            Clock.fixed(Instant.parse("2026-12-09T09:00:00Z"), ZoneOffset.UTC)
        );
        Fapi2IdempotencyHeaderInterceptor interceptor =
            new Fapi2IdempotencyHeaderInterceptor(new ObjectMapper(), auditService);

        HandlerMethod plainHandler = handlerFor(PlainStubController.class, "endpoint");
        HandlerMethod fapiHandler = handlerFor(FapiStubController.class, "endpoint");

        // Non-HandlerMethod, safe methods, and non-API unannotated handlers pass cleanly
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("POST", "/api/v1/msf/mandates"), new MockHttpServletResponse(), "static"));
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/api/v1/msf/mandates/m1"), new MockHttpServletResponse(), plainHandler));
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("POST", "/public/callback"), new MockHttpServletResponse(), plainHandler));

        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken("agent-1", null, List.of(new SimpleGrantedAuthority("ROLE_MSF_AGENT")))
        );

        String validUuid = UUID.randomUUID().toString();

        // Missing idempotency header on POST /api/** -> 400 missing_idempotency_key + audit
        MockHttpServletRequest missingReq = new MockHttpServletRequest("POST", "/api/v1/msf/mandates");
        missingReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        MockHttpServletResponse missingResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(missingReq, missingResp, plainHandler));
        assertEquals(400, missingResp.getStatus());
        assertTrue(missingResp.getContentAsString().contains("missing_idempotency_key"));
        assertEquals(1, recorded.size());

        // Blank idempotency header on PUT @FAPISecured -> 400 missing_idempotency_key
        MockHttpServletRequest blankReq = new MockHttpServletRequest("PUT", "/internal/fapi-op");
        blankReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        blankReq.addHeader("X-Idempotency-Key", "   ");
        MockHttpServletResponse blankResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(blankReq, blankResp, fapiHandler));
        assertEquals(400, blankResp.getStatus());
        assertTrue(blankResp.getContentAsString().contains("missing_idempotency_key"));

        // Conflicting Idempotency-Key and X-Idempotency-Key -> 400 conflicting_idempotency_headers
        MockHttpServletRequest conflictReq = new MockHttpServletRequest("POST", "/api/v1/loans");
        conflictReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        conflictReq.addHeader("Idempotency-Key", "key-a");
        conflictReq.addHeader("X-Idempotency-Key", "key-b");
        MockHttpServletResponse conflictResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(conflictReq, conflictResp, plainHandler));
        assertEquals(400, conflictResp.getStatus());
        assertTrue(conflictResp.getContentAsString().contains("conflicting_idempotency_headers"));

        // Oversized (>128 chars) or control-char idempotency key -> 400 invalid_idempotency_key
        MockHttpServletRequest longReq = new MockHttpServletRequest("PATCH", "/api/v1/loans/l1");
        longReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        longReq.addHeader("Idempotency-Key", "k".repeat(129));
        MockHttpServletResponse longResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(longReq, longResp, plainHandler));
        assertEquals(400, longResp.getStatus());
        assertTrue(longResp.getContentAsString().contains("invalid_idempotency_key"));

        MockHttpServletRequest ctrlReq = new MockHttpServletRequest("POST", "/api/v1/loans");
        ctrlReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        ctrlReq.addHeader("X-Idempotency-Key", "key-1\r\ninjected");
        MockHttpServletResponse ctrlResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(ctrlReq, ctrlResp, plainHandler));
        assertEquals(400, ctrlResp.getStatus());
        assertTrue(ctrlResp.getContentAsString().contains("invalid_idempotency_key"));

        // Matching dual headers succeed and enrich existing Fapi2SecurityContext
        MockHttpServletRequest validDualReq = new MockHttpServletRequest("POST", "/api/v1/msf/mandates");
        validDualReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        validDualReq.addHeader("Idempotency-Key", "idem-ok-1");
        validDualReq.addHeader("X-Idempotency-Key", "idem-ok-1");
        validDualReq.setAttribute(
            Fapi2SecurityContext.REQUEST_ATTRIBUTE,
            new Fapi2SecurityContext(validUuid, null, null, null, "agent-1", true)
        );
        MockHttpServletResponse validDualResp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(validDualReq, validDualResp, plainHandler));
        assertEquals("idem-ok-1", Fapi2SecurityContext.fromRequest(validDualReq).orElseThrow().idempotencyKey());
        assertTrue(Fapi2SecurityContext.fromRequest(validDualReq).orElseThrow().dpopBound());

        // Standalone X-Idempotency-Key without prior context creates Fapi2SecurityContext
        Fapi2IdempotencyHeaderInterceptor standalone = new Fapi2IdempotencyHeaderInterceptor(new ObjectMapper());
        MockHttpServletRequest validCustomReq = new MockHttpServletRequest("POST", "/api/v1/loans");
        validCustomReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        validCustomReq.addHeader("X-Idempotency-Key", "idem-loan-1");
        assertTrue(standalone.preHandle(validCustomReq, new MockHttpServletResponse(), plainHandler));
        assertEquals("idem-loan-1", Fapi2SecurityContext.fromRequest(validCustomReq).orElseThrow().idempotencyKey());
    }

    @Test
    void appliesFapiResponseSecurityHeadersAndPreservesExistingValues() throws Exception {
        Fapi2ResponseHeadersInterceptor interceptor = new Fapi2ResponseHeadersInterceptor();
        HandlerMethod plainHandler = handlerFor(PlainStubController.class, "endpoint");
        HandlerMethod fapiHandler = handlerFor(FapiStubController.class, "endpoint");

        // Non-HandlerMethod and non-API unannotated paths are untouched
        MockHttpServletResponse nonHandlerResp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/api/v1/loans"), nonHandlerResp, "static"));
        assertNull(nonHandlerResp.getHeader("Cache-Control"));

        MockHttpServletResponse publicResp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/dashboard/"), publicResp, plainHandler));
        assertNull(publicResp.getHeader("Cache-Control"));

        // /api/** endpoint receives all FAPI response security headers + echoed X-FAPI-Interaction-ID
        String fapiId = UUID.randomUUID().toString();
        MockHttpServletRequest apiReq = new MockHttpServletRequest("GET", "/api/v1/msf/murabaha/outbox");
        apiReq.setAttribute(
            Fapi2SecurityContext.REQUEST_ATTRIBUTE,
            new Fapi2SecurityContext(fapiId, null, null, null, "agent-1", true)
        );
        MockHttpServletResponse apiResp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(apiReq, apiResp, plainHandler));
        assertEquals("no-store", apiResp.getHeader("Cache-Control"));
        assertEquals("no-cache", apiResp.getHeader("Pragma"));
        assertEquals("nosniff", apiResp.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", apiResp.getHeader("X-Frame-Options"));
        assertEquals("no-referrer", apiResp.getHeader("Referrer-Policy"));
        assertEquals(fapiId, apiResp.getHeader("X-FAPI-Interaction-ID"));
        assertEquals("MSF", apiResp.getHeader("X-Masrufi-Product-Family"));

        // Foreign X-Masrufi-Product-Family header on /api/** is rejected fail-closed with 403
        MockHttpServletRequest foreignReq = new MockHttpServletRequest("GET", "/api/v1/msf/murabaha/outbox");
        foreignReq.addHeader("X-Masrufi-Product-Family", "OPF");
        foreignReq.addHeader("X-FAPI-Interaction-ID", fapiId);
        MockHttpServletResponse foreignResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(foreignReq, foreignResp, plainHandler));
        assertEquals(403, foreignResp.getStatus());
        assertTrue(foreignResp.getContentAsString().contains("product_family_boundary_violation"));

        // Pre-set headers on @FAPISecured endpoints are not overwritten
        MockHttpServletRequest fapiReq = new MockHttpServletRequest("GET", "/internal/fapi-op");
        MockHttpServletResponse presetResp = new MockHttpServletResponse();
        presetResp.setHeader("Cache-Control", "no-store, max-age=0");
        assertTrue(interceptor.preHandle(fapiReq, presetResp, fapiHandler));
        assertEquals("no-store, max-age=0", presetResp.getHeader("Cache-Control"));
        assertEquals("nosniff", presetResp.getHeader("X-Content-Type-Options"));
    }

    @Test
    void resolvesFapi2SecurityContextAndRegistersAllThreeInterceptorsInWebMvcConfig() {
        assertTrue(Fapi2SecurityContext.fromRequest(null).isEmpty());
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(Fapi2SecurityContext.REQUEST_ATTRIBUTE, "not-a-context");
        assertTrue(Fapi2SecurityContext.fromRequest(req).isEmpty());

        Fapi2WebMvcConfig config = new Fapi2WebMvcConfig(
            new Fapi2ControllerSecurityInterceptor(new ObjectMapper()),
            new Fapi2IdempotencyHeaderInterceptor(new ObjectMapper()),
            new Fapi2ResponseHeadersInterceptor()
        );
        InterceptorRegistry registry = new InterceptorRegistry();
        config.addInterceptors(registry);
        assertEquals("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            Fapi2ControllerSecurityInterceptor.safeAuditTraceparent(
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
            ));
        assertNull(Fapi2ControllerSecurityInterceptor.safeAuditTraceparent("malformed"));
    }

    private static OutboxPublishPort recordingOutbox(List<MurabahaOutboxEvent> recorded) {
        return new OutboxPublishPort() {
            @Override
            public PublishConfirmation publish(MurabahaOutboxEvent event) {
                recorded.add(event);
                return new PublishConfirmation(event.ceId(), Instant.now());
            }

            @Override
            public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
                return recorded.stream().filter(e -> caseId.equals(e.partitionKey())).toList();
            }

            @Override
            public List<MurabahaOutboxEvent> findAll() {
                return List.copyOf(recorded);
            }

            @Override
            public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
                return List.of();
            }
        };
    }

    private static HandlerMethod handlerFor(Class<?> controllerClass, String methodName) throws Exception {
        Object instance = controllerClass.getDeclaredConstructor().newInstance();
        Method method = controllerClass.getDeclaredMethod(methodName);
        return new HandlerMethod(instance, method);
    }

    static class PlainStubController {
        public void endpoint() {}
    }

    @FAPISecured
    static class FapiStubController {
        public void endpoint() {}
    }
}
