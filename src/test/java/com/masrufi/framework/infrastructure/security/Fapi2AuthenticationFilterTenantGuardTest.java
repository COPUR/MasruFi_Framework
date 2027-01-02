package com.masrufi.framework.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier.VerifiedAccessToken;
import jakarta.servlet.FilterChain;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class Fapi2AuthenticationFilterTenantGuardTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsUnsolicitedTenantHeaderWith403AndClearsContext() throws Exception {
        Fapi2JwsVerifier verifier = mock(Fapi2JwsVerifier.class);
        Fapi2AuthenticationFilter filter = new Fapi2AuthenticationFilter(new ObjectMapper(), verifier);

        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken("stale-user", null));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/msf/cases");
        request.addHeader("X-Tenant-Id", "not-a-valid-tenant");
        request.addHeader("X-FAPI-Interaction-ID", "11111111-1111-1111-1111-111111111111");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("unsolicited_tenant_header");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verifyNoInteractions(chain);
        verifyNoInteractions(verifier);
    }

    @Test
    void rejectsBlankAndMixedCaseTenantHeadersBeforeAuthAndClearsContext() throws Exception {
        Fapi2JwsVerifier verifier = mock(Fapi2JwsVerifier.class);
        Fapi2AuthenticationFilter filter = new Fapi2AuthenticationFilter(new ObjectMapper(), verifier);

        for (String[] headerPair : new String[][] {{"X-Tenant-Id", ""}, {"x-tenant-id", "tenant-a"}}) {
            SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("stale-user", null));
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/msf/mandates");
            request.addHeader(headerPair[0], headerPair[1]);
            request.addHeader("Authorization", "DPoP dummy-token");
            request.addHeader("DPoP", "dummy-proof");
            request.addHeader("X-FAPI-Interaction-ID", "11111111-1111-1111-1111-111111111111");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(response.getContentAsString()).contains("unsolicited_tenant_header");
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verifyNoInteractions(chain);
            verifyNoInteractions(verifier);
        }
    }

    @Test
    void clearsStaleSecurityContextOnEveryEarlyFailurePath() throws Exception {
        Fapi2JwsVerifier verifier = mock(Fapi2JwsVerifier.class);
        Fapi2AuthenticationFilter filter = new Fapi2AuthenticationFilter(new ObjectMapper(), verifier);
        FilterChain chain = mock(FilterChain.class);

        // 1. Missing Authorization header
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken("stale-missing-bearer", null));
        MockHttpServletRequest missingBearer = new MockHttpServletRequest("GET", "/api/v1/msf/cases");
        MockHttpServletResponse missingBearerRes = new MockHttpServletResponse();
        filter.doFilter(missingBearer, missingBearerRes, chain);
        assertThat(missingBearerRes.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 2. Missing DPoP header
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken("stale-missing-dpop", null));
        MockHttpServletRequest missingDpop = new MockHttpServletRequest("GET", "/api/v1/msf/cases");
        missingDpop.addHeader("Authorization", "DPoP some-token");
        MockHttpServletResponse missingDpopRes = new MockHttpServletResponse();
        filter.doFilter(missingDpop, missingDpopRes, chain);
        assertThat(missingDpopRes.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 3. Invalid X-FAPI-Interaction-ID after verified Bearer + DPoP
        when(verifier.verifyBearerJwt(anyString())).thenReturn(
            new VerifiedAccessToken("agent-1", List.of("ROLE_MSF_AGENT"), "jkt-1", "ath-1")
        );
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken("stale-invalid-fapi-id", null));
        MockHttpServletRequest badFapiId = new MockHttpServletRequest("GET", "/api/v1/msf/cases");
        badFapiId.addHeader("Authorization", "DPoP valid-token");
        badFapiId.addHeader("DPoP", "valid-proof");
        badFapiId.addHeader("X-FAPI-Interaction-ID", "not-a-uuid");
        MockHttpServletResponse badFapiIdRes = new MockHttpServletResponse();
        filter.doFilter(badFapiId, badFapiIdRes, chain);
        assertThat(badFapiIdRes.getStatus()).isEqualTo(400);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verifyNoInteractions(chain);
    }
}
