package com.masrufi.framework.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.infrastructure.security.Fapi2JwsVerifier.VerifiedAccessToken;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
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
    void rejectsUuidShapedUnsolicitedTenantHeaderWith403() throws Exception {
        Fapi2JwsVerifier verifier = mock(Fapi2JwsVerifier.class);
        Fapi2AuthenticationFilter filter = new Fapi2AuthenticationFilter(new ObjectMapper(), verifier);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/msf/cases");
        request.addHeader("X-Tenant-Id", "22222222-2222-2222-2222-222222222222");
        request.addHeader("X-FAPI-Interaction-ID", "11111111-1111-1111-1111-111111111111");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("unsolicited_tenant_header");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verifyNoInteractions(chain);
    }

    @Test
    void clearsSecurityContextInFinallyWhenDownstreamFilterThrows() throws Exception {
        Fapi2JwsVerifier verifier = mock(Fapi2JwsVerifier.class);
        VerifiedAccessToken token = new VerifiedAccessToken(
                "agent-subject",
                List.of("ROLE_AGENT"),
                "thumbprint-1",
                "jti-1"
        );
        when(verifier.verifyBearerJwt("valid-token")).thenReturn(token);
        Fapi2AuthenticationFilter filter = new Fapi2AuthenticationFilter(new ObjectMapper(), verifier);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/msf/cases");
        request.setScheme("https");
        request.setServerName("api.masrufi.example");
        request.setServerPort(443);
        request.addHeader("Authorization", "DPoP valid-token");
        request.addHeader("DPoP", "valid-dpop-proof");
        request.addHeader("X-FAPI-Interaction-ID", "11111111-1111-1111-1111-111111111111");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        doThrow(new ServletException("downstream-boom")).when(chain).doFilter(any(), any());

        assertThatThrownBy(() -> filter.doFilter(request, response, chain))
                .isInstanceOf(ServletException.class)
                .hasMessage("downstream-boom");

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
