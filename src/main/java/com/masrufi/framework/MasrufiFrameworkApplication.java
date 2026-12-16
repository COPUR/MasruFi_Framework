package com.masrufi.framework;

import com.masrufi.framework.application.idempotency.IdempotencyProperties;
import com.masrufi.framework.application.murabaha.AgentKillSwitchProperties;
import com.masrufi.framework.application.murabaha.ContractCompatibilityProperties;
import com.masrufi.framework.application.murabaha.MurabahaAssetOwnershipProperties;
import com.masrufi.framework.application.murabaha.MurabahaObservabilityProperties;
import com.masrufi.framework.application.murabaha.MurabahaOutboxProperties;
import com.masrufi.framework.application.murabaha.ProductFamilyBoundaryProperties;
import com.masrufi.framework.application.waterfall.PaymentWaterfallProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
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
        SpringApplication.run(MasrufiFrameworkApplication.class, args);
    }
}
