package com.masrufi.framework;

import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.murabaha.AgentKillSwitchProperties;
import com.masrufi.framework.application.murabaha.ContractCompatibilityProperties;
import com.masrufi.framework.application.murabaha.MurabahaAssetOwnershipProperties;
import com.masrufi.framework.application.murabaha.MurabahaObservabilityProperties;
import com.masrufi.framework.application.murabaha.MurabahaOutboxProperties;
import com.masrufi.framework.application.murabaha.ProductFamilyBoundaryProperties;
import com.masrufi.framework.application.waterfall.PaymentWaterfallProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableConfigurationProperties({
    PaymentWaterfallProperties.class,
    IdempotencyProperties.class,
    AgentKillSwitchProperties.class,
    MurabahaOutboxProperties.class,
    ProductFamilyBoundaryProperties.class,
    MurabahaAssetOwnershipProperties.class,
    ContractCompatibilityProperties.class,
    MurabahaObservabilityProperties.class
})
public class MasrufiFrameworkApplication {

    public static void main(String[] args) {
        for (String arg : args) {
            if ("--healthcheck".equals(arg)) {
                System.exit(probeLocalHealth());
            }
        }
        SpringApplication.run(MasrufiFrameworkApplication.class, args);
    }

    static int resolveHealthPort(String rawPort) {
        String candidate = (rawPort == null || rawPort.isBlank()) ? "8080" : rawPort.trim();
        int port;
        try {
            port = Integer.parseInt(candidate);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("PORT must be a valid integer between 1 and 65535", ex);
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("PORT must be between 1 and 65535");
        }
        return port;
    }

    static int probeHealth(URI uri) {
        try {
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
            HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(3))
                .GET()
                .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return (response.statusCode() == 200 && response.body() != null && response.body().contains("\"UP\""))
                ? 0
                : 1;
        } catch (Exception ex) {
            return 1;
        }
    }

    private static int probeLocalHealth() {
        try {
            int port = resolveHealthPort(System.getenv("PORT"));
            return probeHealth(URI.create("http://127.0.0.1:" + port + "/actuator/health"));
        } catch (IllegalArgumentException ex) {
            return 1;
        }
    }
}
