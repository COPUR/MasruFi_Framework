package com.masrufi.framework.acceptance;

import com.masrufi.framework.MasrufiFrameworkApplication;
import io.cucumber.spring.CucumberContextConfiguration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Spring Boot + Cucumber test context backed by singleton MSF Testcontainers, FAPI 2.0 JWS keys, and a fixed UTC clock.
 */
@CucumberContextConfiguration
@SpringBootTest(
    classes = {MasrufiFrameworkApplication.class, MsfAcceptanceSpringConfig.FixedClockConfig.class},
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
public class MsfAcceptanceSpringConfig {

    public static final Instant FIXED_INSTANT = Instant.parse("2026-12-05T10:00:00Z");

    @DynamicPropertySource
    static void registerTestcontainersProperties(DynamicPropertyRegistry registry) {
        MsfTestcontainersEnvironment.registerProperties(registry);
        MurabahaCaseBuilder.registerFapi2Properties(registry);
        registry.add("masrufi.kill-switch.enabled", () -> "true");
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock acceptanceFixedClock() {
            return Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC);
        }
    }
}
