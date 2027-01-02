package com.masrufi.framework.api.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.ui.LocalOidcController.LocalTokenRequest;
import com.masrufi.framework.infrastructure.security.Fapi2SecurityProperties;
import com.masrufi.framework.infrastructure.security.LocalOidcIssuerService;
import com.masrufi.framework.infrastructure.security.LocalOidcIssuerService.IssuedToken;
import com.masrufi.framework.infrastructure.security.LocalOidcProperties;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

class LocalOidcControllerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void returns404OnAllEndpointsWhenLocalIssuerIsDisabled() {
        LocalOidcIssuerService issuer = mock(LocalOidcIssuerService.class);
        when(issuer.isEnabled()).thenReturn(false);
        LocalOidcController controller = new LocalOidcController(issuer, objectMapper);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/.well-known/openid-configuration");
        assertThat(controller.discovery(request).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.jwks().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.token(new LocalTokenRequest("agent", "pw", Map.of("kty", "EC"))).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void discoveryResolvesOriginWithAndWithoutHostHeaderAndJwksReturnsKeys() {
        LocalOidcIssuerService issuer = mock(LocalOidcIssuerService.class);
        when(issuer.isEnabled()).thenReturn(true);
        when(issuer.getDiscoveryMetadata("http://127.0.0.1:18200")).thenReturn(Map.of("issuer", "http://127.0.0.1:18200"));
        when(issuer.getDiscoveryMetadata(null)).thenReturn(Map.of("issuer", "http://localhost:8080"));
        when(issuer.getJwks()).thenReturn(Map.of("keys", List.of()));

        LocalOidcController controller = new LocalOidcController(issuer, objectMapper);

        MockHttpServletRequest withHost = new MockHttpServletRequest("GET", "/.well-known/openid-configuration");
        withHost.setScheme("http");
        withHost.addHeader("Host", "127.0.0.1:18200");
        assertThat(controller.discovery(withHost).getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(issuer).getDiscoveryMetadata("http://127.0.0.1:18200");

        MockHttpServletRequest blankHost = new MockHttpServletRequest("GET", "/.well-known/openid-configuration");
        blankHost.addHeader("Host", "   ");
        assertThat(controller.discovery(blankHost).getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(issuer).getDiscoveryMetadata(null);

        ResponseEntity<Map<String, Object>> jwksResp = controller.jwks();
        assertThat(jwksResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jwksResp.getBody()).containsKey("keys");
    }

    @Test
    void tokenEndpointHandlesSuccessUnauthorizedAndBadRequest() {
        LocalOidcIssuerService issuer = mock(LocalOidcIssuerService.class);
        when(issuer.isEnabled()).thenReturn(true);
        when(issuer.authenticateAndIssue(eq("agent-1"), eq("ok"), any()))
            .thenReturn(new IssuedToken("jwt-token", "DPoP", 300L, "agent-1", List.of("ROLE_AGENT")));
        when(issuer.authenticateAndIssue(eq("agent-1"), eq("bad"), any()))
            .thenThrow(new SecurityException("bad credentials"));
        when(issuer.authenticateAndIssue(eq("agent-1"), eq("malformed"), any()))
            .thenThrow(new IllegalArgumentException("invalid dpop jwk"));

        LocalOidcController controller = new LocalOidcController(issuer, objectMapper);

        ResponseEntity<Map<String, Object>> ok = controller.token(
            new LocalTokenRequest("agent-1", "ok", Map.of("kty", "EC"))
        );
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ok.getBody()).containsEntry("access_token", "jwt-token").containsEntry("token_type", "DPoP");

        ResponseEntity<Map<String, Object>> unauth = controller.token(
            new LocalTokenRequest("agent-1", "bad", Map.of("kty", "EC"))
        );
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unauth.getHeaders().getFirst("WWW-Authenticate")).isEqualTo("DPoP");
        assertThat(unauth.getBody()).containsEntry("error", "invalid_client");

        ResponseEntity<Map<String, Object>> badReq = controller.token(
            new LocalTokenRequest("agent-1", "malformed", Map.of("kty", "EC"))
        );
        assertThat(badReq.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badReq.getBody()).containsEntry("error", "invalid_request");
    }

    @Test
    void discoveryRejectsNonLoopbackOrPoisonedHostHeaderAndFallsBackToLoopbackOrigin() {
        LocalOidcProperties oidcProperties = new LocalOidcProperties();
        oidcProperties.setAuthMode("local-issuer");
        oidcProperties.setPublicBaseUrl("http://localhost:18200");
        Fapi2SecurityProperties fapi2Properties = new Fapi2SecurityProperties();
        fapi2Properties.setIssuer("http://localhost:18200");
        fapi2Properties.setAudience("https://api.masrufi.example");

        LocalOidcIssuerService realIssuer = new LocalOidcIssuerService(
            oidcProperties,
            fapi2Properties,
            objectMapper,
            Clock.systemUTC()
        );
        LocalOidcController controller = new LocalOidcController(realIssuer, objectMapper);

        for (String poisonedHost : List.of(
            "evil.attacker.example",
            "127.0.0.1@evil.example",
            "localhost:18200/evil?x=1",
            "localhost:18200\r\nX-Injected: 1"
        )) {
            MockHttpServletRequest poisonedRequest = new MockHttpServletRequest("GET", "/.well-known/openid-configuration");
            poisonedRequest.setScheme("http");
            poisonedRequest.addHeader("Host", poisonedHost);
            ResponseEntity<Map<String, Object>> response = controller.discovery(poisonedRequest);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody())
                .as("Host '%s' must not poison OIDC discovery endpoints", poisonedHost)
                .containsEntry("token_endpoint", "http://localhost:18200/oauth/token")
                .containsEntry("jwks_uri", "http://localhost:18200/jwks.json");
        }

        MockHttpServletRequest validLoopback = new MockHttpServletRequest("GET", "/.well-known/openid-configuration");
        validLoopback.setScheme("http");
        validLoopback.addHeader("Host", "127.0.0.1:18200");
        ResponseEntity<Map<String, Object>> loopbackResponse = controller.discovery(validLoopback);
        assertThat(loopbackResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loopbackResponse.getBody())
            .containsEntry("token_endpoint", "http://127.0.0.1:18200/oauth/token")
            .containsEntry("jwks_uri", "http://127.0.0.1:18200/jwks.json");
    }
}
