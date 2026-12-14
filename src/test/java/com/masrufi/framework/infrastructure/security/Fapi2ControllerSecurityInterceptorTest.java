package com.masrufi.framework.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;

class Fapi2ControllerSecurityInterceptorTest {

    private final Fapi2ControllerSecurityInterceptor interceptor =
        new Fapi2ControllerSecurityInterceptor(new ObjectMapper());

    @AfterEach
    void cleanupContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enforcesDpopAndFapiAnnotationsFailClosedAndPassesValidHeaders() throws Exception {
        HandlerMethod securedHandler = handlerFor(SecuredStubController.class, "endpoint");
        HandlerMethod plainHandler = handlerFor(UnsecuredStubController.class, "endpoint");

        // Non-HandlerMethod and non-API unannotated handlers pass cleanly
        assertTrue(interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), "static-handler"));
        assertTrue(interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), plainHandler));

        // Unannotated controller under /api/** is STILL enforced automatically fail-closed
        MockHttpServletRequest unannotatedApiReq = new MockHttpServletRequest("GET", "/api/v1/unannotated");
        unannotatedApiReq.addHeader("X-FAPI-Interaction-ID", UUID.randomUUID().toString());
        MockHttpServletResponse unannotatedApiResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(unannotatedApiReq, unannotatedApiResp, plainHandler));
        assertEquals(401, unannotatedApiResp.getStatus());
        assertEquals("DPoP", unannotatedApiResp.getHeader("WWW-Authenticate"));

        // Unauthenticated -> 401 invalid_dpop_proof + WWW-Authenticate: DPoP
        MockHttpServletRequest unauthReq = new MockHttpServletRequest("POST", "/api/v1/ai/analyze/loan-application");
        unauthReq.addHeader("DPoP", "proof");
        unauthReq.addHeader("X-FAPI-Interaction-ID", UUID.randomUUID().toString());
        MockHttpServletResponse unauthResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(unauthReq, unauthResp, securedHandler));
        assertEquals(401, unauthResp.getStatus());
        assertEquals("DPoP", unauthResp.getHeader("WWW-Authenticate"));
        assertTrue(unauthResp.getContentAsString().contains("invalid_dpop_proof"));

        // Authenticate SecurityContext
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(
                "officer-1",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_LOAN_OFFICER"))
            )
        );

        // Missing DPoP header -> 401
        MockHttpServletRequest noDpopReq = new MockHttpServletRequest("POST", "/api/v1/ai/analyze/loan-application");
        noDpopReq.addHeader("X-FAPI-Interaction-ID", UUID.randomUUID().toString());
        MockHttpServletResponse noDpopResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(noDpopReq, noDpopResp, securedHandler));
        assertEquals(401, noDpopResp.getStatus());
        assertEquals("DPoP", noDpopResp.getHeader("WWW-Authenticate"));

        // Invalid X-FAPI-Interaction-ID (non-UUID and non-canonical short UUID) -> 400
        MockHttpServletRequest badFapiReq = new MockHttpServletRequest("POST", "/api/v1/ai/analyze/loan-application");
        badFapiReq.addHeader("DPoP", "proof-jwt");
        badFapiReq.addHeader("X-FAPI-Interaction-ID", "not-a-uuid");
        MockHttpServletResponse badFapiResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(badFapiReq, badFapiResp, securedHandler));
        assertEquals(400, badFapiResp.getStatus());
        assertTrue(badFapiResp.getContentAsString().contains("invalid_fapi_interaction_id"));

        MockHttpServletRequest shortUuidReq = new MockHttpServletRequest("GET", "/api/v1/unannotated");
        shortUuidReq.addHeader("DPoP", "proof-jwt");
        shortUuidReq.addHeader("X-FAPI-Interaction-ID", "1-2-3-4-5");
        MockHttpServletResponse shortUuidResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(shortUuidReq, shortUuidResp, plainHandler));
        assertEquals(400, shortUuidResp.getStatus());

        // Blank and oversized optional X-FAPI-Auth-Date -> 400
        String validUuid = UUID.randomUUID().toString();
        MockHttpServletRequest badAuthDateReq = new MockHttpServletRequest("POST", "/api/v1/ai/analyze/loan-application");
        badAuthDateReq.addHeader("DPoP", "proof-jwt");
        badAuthDateReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        badAuthDateReq.addHeader("X-FAPI-Auth-Date", "   ");
        MockHttpServletResponse badAuthDateResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(badAuthDateReq, badAuthDateResp, securedHandler));
        assertEquals(400, badAuthDateResp.getStatus());

        MockHttpServletRequest longAuthDateReq = new MockHttpServletRequest("POST", "/api/v1/loans");
        longAuthDateReq.addHeader("DPoP", "proof-jwt");
        longAuthDateReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        longAuthDateReq.addHeader("X-FAPI-Auth-Date", "A".repeat(65));
        MockHttpServletResponse longAuthDateResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(longAuthDateReq, longAuthDateResp, securedHandler));
        assertEquals(400, longAuthDateResp.getStatus());

        // Blank, oversized, or control-char optional X-FAPI-Customer-IP-Address -> 400
        MockHttpServletRequest badIpReq = new MockHttpServletRequest("POST", "/api/v1/ai/analyze/loan-application");
        badIpReq.addHeader("DPoP", "proof-jwt");
        badIpReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        badIpReq.addHeader("X-FAPI-Customer-IP-Address", " ");
        MockHttpServletResponse badIpResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(badIpReq, badIpResp, securedHandler));
        assertEquals(400, badIpResp.getStatus());

        MockHttpServletRequest longIpReq = new MockHttpServletRequest("POST", "/api/v1/loans");
        longIpReq.addHeader("DPoP", "proof-jwt");
        longIpReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        longIpReq.addHeader("X-FAPI-Customer-IP-Address", "1".repeat(65));
        MockHttpServletResponse longIpResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(longIpReq, longIpResp, securedHandler));
        assertEquals(400, longIpResp.getStatus());

        MockHttpServletRequest ctrlAuthDateReq = new MockHttpServletRequest("POST", "/api/v1/loans");
        ctrlAuthDateReq.addHeader("DPoP", "proof-jwt");
        ctrlAuthDateReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        ctrlAuthDateReq.addHeader("X-FAPI-Auth-Date", "Sat, 05 Dec 2026\n12:00:00 GMT");
        MockHttpServletResponse ctrlAuthDateResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(ctrlAuthDateReq, ctrlAuthDateResp, securedHandler));
        assertEquals(400, ctrlAuthDateResp.getStatus());

        MockHttpServletRequest ctrlIpReq = new MockHttpServletRequest("POST", "/api/v1/loans");
        ctrlIpReq.addHeader("DPoP", "proof-jwt");
        ctrlIpReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        ctrlIpReq.addHeader("X-FAPI-Customer-IP-Address", "203.0.113.10\r\n");
        MockHttpServletResponse ctrlIpResp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(ctrlIpReq, ctrlIpResp, securedHandler));
        assertEquals(400, ctrlIpResp.getStatus());

        // Valid request passes, echoes X-FAPI-Interaction-ID, and attaches Fapi2SecurityContext
        MockHttpServletRequest validReq = new MockHttpServletRequest("POST", "/api/v1/ai/analyze/loan-application");
        validReq.addHeader("DPoP", "proof-jwt");
        validReq.addHeader("X-FAPI-Interaction-ID", validUuid);
        validReq.addHeader("X-FAPI-Auth-Date", "Sat, 05 Dec 2026 12:00:00 GMT");
        validReq.addHeader("X-FAPI-Customer-IP-Address", "192.168.1.100");
        MockHttpServletResponse validResp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(validReq, validResp, securedHandler));
        assertEquals(validUuid, validResp.getHeader("X-FAPI-Interaction-ID"));

        Optional<Fapi2SecurityContext> ctxOpt = Fapi2SecurityContext.fromRequest(validReq);
        assertTrue(ctxOpt.isPresent());
        Fapi2SecurityContext ctx = ctxOpt.get();
        assertEquals(validUuid, ctx.interactionId());
        assertEquals("Sat, 05 Dec 2026 12:00:00 GMT", ctx.authDate());
        assertEquals("192.168.1.100", ctx.customerIpAddress());
        assertEquals("officer-1", ctx.actorId());
        assertTrue(ctx.dpopBound());

        // Verify interceptor wired with AuditService logs security violations safely even with malformed traceparent
        List<MurabahaOutboxEvent> recorded = new ArrayList<>();
        OutboxPublishPort outbox = new OutboxPublishPort() {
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
        AuditService auditService = AuditService.inMemoryBacked(
            outbox,
            new ObjectMapper(),
            Clock.fixed(Instant.parse("2026-12-05T12:00:00Z"), ZoneOffset.UTC)
        );
        Fapi2ControllerSecurityInterceptor auditedInterceptor =
            new Fapi2ControllerSecurityInterceptor(new ObjectMapper(), auditService);
        MockHttpServletRequest rejectedReq = new MockHttpServletRequest("POST", "/api/v1/loans");
        rejectedReq.addHeader("DPoP", "proof-jwt");
        rejectedReq.addHeader("X-FAPI-Interaction-ID", "bad-uuid");
        rejectedReq.addHeader("X-FAPI-Customer-IP-Address", "203.0.113.88");
        rejectedReq.addHeader("traceparent", "00-00000000000000000000000000000000-0000000000000000-01");
        MockHttpServletResponse rejectedResp = new MockHttpServletResponse();
        assertFalse(auditedInterceptor.preHandle(rejectedReq, rejectedResp, securedHandler));
        assertEquals(400, rejectedResp.getStatus());
        assertEquals(1, recorded.size());
        assertEquals(AuditService.EVENT_SECURITY_VIOLATION, recorded.get(0).ceType());
        assertFalse(recorded.get(0).payloadJson().contains("203.0.113.88"));
    }

    private static HandlerMethod handlerFor(Class<?> controllerClass, String methodName) throws Exception {
        Object instance = controllerClass.getDeclaredConstructor().newInstance();
        Method method = controllerClass.getDeclaredMethod(methodName);
        return new HandlerMethod(instance, method);
    }

    @DPoPSecured
    @FAPISecured
    static class SecuredStubController {
        public void endpoint() {}
    }

    static class UnsecuredStubController {
        public void endpoint() {}
    }
}
