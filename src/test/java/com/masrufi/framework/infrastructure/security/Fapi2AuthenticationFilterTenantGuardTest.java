package com.masrufi.framework.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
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
}
