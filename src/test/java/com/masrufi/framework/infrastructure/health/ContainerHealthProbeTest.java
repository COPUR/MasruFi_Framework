package com.masrufi.framework.infrastructure.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContainerHealthProbeTest {

    @Test
    void validatesPortsAndHealthPathsFailClosed() {
        assertThat(ContainerHealthProbe.resolvePort(null)).isEqualTo(8080);
        assertThat(ContainerHealthProbe.resolvePort("  ")).isEqualTo(8080);
        assertThat(ContainerHealthProbe.resolvePort("8081")).isEqualTo(8081);

        for (String badPort : new String[] {"0", "-1", "65536", "abc", "8080@evil.example"}) {
            assertThatThrownBy(() -> ContainerHealthProbe.resolvePort(badPort))
                .isInstanceOf(IllegalArgumentException.class);
        }

        assertThat(ContainerHealthProbe.resolveHealthPath(null)).isEqualTo("/actuator/health");
        assertThat(ContainerHealthProbe.resolveHealthPath("  ")).isEqualTo("/actuator/health");
        assertThat(ContainerHealthProbe.resolveHealthPath("/actuator/health/readiness"))
            .isEqualTo("/actuator/health/readiness");

        for (String badPath : new String[] {
            "actuator/health",
            "/actuator/../secret",
            "/http://evil.example",
            "/health@evil.example",
            "/health?x=1",
            "/health#frag",
            "/health\r\nInjected: 1",
            "/health bad"
        }) {
            assertThatThrownBy(() -> ContainerHealthProbe.resolveHealthPath(badPath))
                .isInstanceOf(IllegalArgumentException.class);
        }

        URI loopback = ContainerHealthProbe.buildLoopbackUri(8080, "/actuator/health");
        assertThat(loopback.getScheme()).isEqualTo("http");
        assertThat(loopback.getPort()).isEqualTo(8080);
        assertThat(loopback.getPath()).isEqualTo("/actuator/health");
    }

    @Test
    void probesLiveHttpEndpointsAndHandlesEnvironmentLookup() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/not-up", exchange -> {
            byte[] body = "{\"status\":\"OUT_OF_SERVICE\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/down", exchange -> {
            byte[] body = "{\"status\":\"DOWN\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            assertThat(ContainerHealthProbe.probeFromEnvironment(
                Map.of("PORT", Integer.toString(port), "HEALTHCHECK_PATH", "/actuator/health")::get
            )).isZero();
            assertThat(ContainerHealthProbe.probeFromEnvironment(
                Map.of("PORT", Integer.toString(port), "HEALTHCHECK_PATH", "/not-up")::get
            )).isEqualTo(1);
            assertThat(ContainerHealthProbe.probeFromEnvironment(
                Map.of("PORT", Integer.toString(port), "HEALTHCHECK_PATH", "/down")::get
            )).isEqualTo(1);
            assertThat(ContainerHealthProbe.probeFromEnvironment(
                Map.of("PORT", "invalid")::get
            )).isEqualTo(1);
            assertThat(ContainerHealthProbe.probeFromEnvironment(
                Map.of("PORT", Integer.toString(port), "HEALTHCHECK_PATH", "bad-path")::get
            )).isEqualTo(1);
            assertThat(ContainerHealthProbe.probe(URI.create("http://127.0.0.1:1/unreachable"))).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }
}
