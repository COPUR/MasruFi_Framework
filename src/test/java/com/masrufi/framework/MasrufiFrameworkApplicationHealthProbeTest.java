package com.masrufi.framework;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MasrufiFrameworkApplicationHealthProbeTest {

    @Test
    void resolvesDefaultAndValidPortsAndRejectsInvalidPorts() {
        assertThat(MasrufiFrameworkApplication.resolveHealthPort(null)).isEqualTo(8080);
        assertThat(MasrufiFrameworkApplication.resolveHealthPort("   ")).isEqualTo(8080);
        assertThat(MasrufiFrameworkApplication.resolveHealthPort("8081")).isEqualTo(8081);

        assertThatThrownBy(() -> MasrufiFrameworkApplication.resolveHealthPort("0"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MasrufiFrameworkApplication.resolveHealthPort("70000"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MasrufiFrameworkApplication.resolveHealthPort("8080@evil.example"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void probesHealthEndpointAndDistinguishesUpFromDown() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/up", exchange -> {
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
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
            assertThat(MasrufiFrameworkApplication.probeHealth(URI.create("http://127.0.0.1:" + port + "/up")))
                .isEqualTo(0);
            assertThat(MasrufiFrameworkApplication.probeHealth(URI.create("http://127.0.0.1:" + port + "/down")))
                .isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }
}
