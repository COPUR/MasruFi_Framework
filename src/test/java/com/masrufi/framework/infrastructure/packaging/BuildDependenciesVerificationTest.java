package com.masrufi.framework.infrastructure.packaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.api.ai.AIAssistantRestController;
import com.masrufi.framework.api.loan.LoanController;
import com.masrufi.framework.api.loan.LoanDtos;
import com.masrufi.framework.api.murabaha.MurabahaJourneyController;
import com.masrufi.framework.api.ui.LocalOidcController;
import com.masrufi.framework.api.ui.OperatorDashboardController;
import com.masrufi.framework.infrastructure.security.Fapi2ControllerSecurityInterceptor;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.math.BigDecimal;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

@SpringBootTest
class BuildDependenciesVerificationTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Validator validator;

    @Autowired
    private MeterRegistry meterRegistry;

    @Test
    void settingsGradlePinsRootProjectName() throws IOException {
        Path settingsGradle = Path.of("settings.gradle");
        assertTrue(Files.exists(settingsGradle), "settings.gradle must exist at repository root");
        String content = Files.readString(settingsGradle, StandardCharsets.UTF_8);
        assertTrue(
            content.contains("rootProject.name = 'masrufi-framework'"),
            "settings.gradle must pin rootProject.name = 'masrufi-framework'"
        );
    }

    @Test
    void javaCompilerPreservesParameterNamesForControllers() {
        List<Method> controllerHandlers = List.of(
            findMethodByName(LoanController.class, "createLoan"),
            findMethodByName(LoanController.class, "getLoan"),
            findMethodByName(AIAssistantRestController.class, "analyzeLoanApplication"),
            findMethodByName(MurabahaJourneyController.class, "createMandate"),
            findMethodByName(MurabahaJourneyController.class, "getCase")
        );

        for (Method method : controllerHandlers) {
            for (Parameter parameter : method.getParameters()) {
                assertTrue(
                    parameter.isNamePresent(),
                    () -> "Expected bytecode parameter name (-parameters) for "
                        + method.getDeclaringClass().getSimpleName()
                        + "#" + method.getName()
                        + " parameter " + parameter.getType().getSimpleName()
                );
            }
        }
    }

    @Test
    void configurationPropertiesMetadataGeneratedForSecurityAndWaterfall() throws IOException {
        Enumeration<URL> resources = getClass().getClassLoader()
            .getResources("META-INF/spring-configuration-metadata.json");
        StringBuilder mergedMetadata = new StringBuilder();
        while (resources.hasMoreElements()) {
            URL url = resources.nextElement();
            try (InputStream stream = url.openStream()) {
                mergedMetadata.append(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
            }
        }
        String metadata = mergedMetadata.toString();
        assertTrue(
            metadata.contains("\"name\": \"masrufi.security.fapi2\"")
                || metadata.contains("\"name\":\"masrufi.security.fapi2\""),
            "Expected generated configuration metadata for masrufi.security.fapi2"
        );
        assertTrue(
            metadata.contains("\"name\": \"masrufi.security\"")
                || metadata.contains("\"name\":\"masrufi.security\""),
            "Expected generated configuration metadata for masrufi.security"
        );
        assertTrue(
            metadata.contains("\"name\": \"masrufi.banking.waterfall\"")
                || metadata.contains("\"name\":\"masrufi.banking.waterfall\""),
            "Expected generated configuration metadata for masrufi.banking.waterfall"
        );
    }

    @Test
    void requiredControllerDependenciesExplicitlyDeclaredAndResolvable() throws Exception {
        String buildGradle = Files.readString(Path.of("build.gradle"), StandardCharsets.UTF_8);

        List<String> requiredDeclarations = List.of(
            "org.springframework.boot:spring-boot-starter-aspectj",
            "org.springframework.boot:spring-boot-configuration-processor",
            "com.fasterxml.jackson.datatype:jackson-datatype-jsr310",
            "jakarta.validation:jakarta.validation-api",
            "io.micrometer:micrometer-core",
            "org.springframework.boot:spring-boot-starter-web",
            "org.springframework.boot:spring-boot-starter-security",
            "org.springframework.boot:spring-boot-starter-validation",
            "org.springframework.boot:spring-boot-starter-actuator",
            "org.springframework.boot:spring-boot-starter-data-jpa",
            "org.springframework.boot:spring-boot-starter-data-redis",
            "org.springframework.kafka:spring-kafka"
        );
        for (String coordinate : requiredDeclarations) {
            assertTrue(
                buildGradle.contains(coordinate),
                () -> "build.gradle must explicitly declare " + coordinate
            );
        }

        List<String> runtimeClasses = List.of(
            "org.aspectj.lang.annotation.Aspect",
            "com.fasterxml.jackson.datatype.jsr310.JavaTimeModule",
            "jakarta.validation.Validator",
            "org.springframework.security.access.prepost.PreAuthorize",
            "io.micrometer.core.instrument.MeterRegistry"
        );
        for (String className : runtimeClasses) {
            assertNotNull(Class.forName(className), () -> "Expected class on runtime classpath: " + className);
        }
    }

    @Test
    void allControllerBeansValidationMetricsAndJavaTimeWiredInContext() throws Exception {
        assertNotNull(applicationContext.getBean(LoanController.class));
        assertNotNull(applicationContext.getBean(AIAssistantRestController.class));
        assertNotNull(applicationContext.getBean(MurabahaJourneyController.class));
        assertNotNull(applicationContext.getBean(OperatorDashboardController.class));
        assertNotNull(applicationContext.getBean(LocalOidcController.class));
        assertNotNull(applicationContext.getBean(Fapi2ControllerSecurityInterceptor.class));

        Instant now = Instant.parse("2026-12-11T21:30:00Z");
        String instantJson = objectMapper.writeValueAsString(now);
        assertEquals(now, objectMapper.readValue(instantJson, Instant.class));

        LocalDate today = LocalDate.of(2026, 12, 11);
        String dateJson = objectMapper.writeValueAsString(today);
        assertEquals(today, objectMapper.readValue(dateJson, LocalDate.class));

        LoanDtos.CreateLoanRequest validLoan = new LoanDtos.CreateLoanRequest(
            "lender-build-check",
            "borrower-build-check",
            new LoanDtos.LoanAssetDto("COMMODITY", "GOLD", new BigDecimal("10.00")),
            new BigDecimal("1000.00"),
            "AED",
            today.plusDays(30),
            "Build verification probe"
        );
        Set<ConstraintViolation<LoanDtos.CreateLoanRequest>> violations = validator.validate(validLoan);
        assertTrue(violations.isEmpty(), "Expected valid DTO without constraint violations");

        Counter counter = meterRegistry.counter("msf.build.verification.probe");
        counter.increment();
        assertFalse(Double.isNaN(counter.count()));
        assertTrue(counter.count() >= 1.0d);
    }

    private static Method findMethodByName(Class<?> type, String name) {
        return Arrays.stream(type.getDeclaredMethods())
            .filter(method -> method.getName().equals(name))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Method not found: " + type.getSimpleName() + "#" + name));
    }
}
