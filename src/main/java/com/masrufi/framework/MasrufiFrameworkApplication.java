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

    private static int probeLocalHealth() {
        String port = System.getenv().getOrDefault("PORT", "8080");
        try {
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/actuator/health"))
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
}
