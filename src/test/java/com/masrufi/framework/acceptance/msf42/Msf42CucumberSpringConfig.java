package com.masrufi.framework.acceptance.msf42;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;
import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.acceptance.MsfAcceptanceSpringConfig;
import com.masrufi.framework.acceptance.RunMsf42AcceptanceSuite;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.cucumber.spring.CucumberContextConfiguration;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.platform.suite.api.ConfigurationParameter;

/**
 * Verifies that MSF-42 acceptance tests execute under the single canonical Testcontainers
 * {@link MsfAcceptanceSpringConfig} context without duplicate Cucumber configuration or steps.
 */
class Msf42CucumberSpringConfig {

    @Test
    void msf42SuiteUsesCanonicalAcceptanceGlueWithoutDuplicateCucumberContext() {
        ConfigurationParameter[] params = RunMsf42AcceptanceSuite.class.getAnnotationsByType(ConfigurationParameter.class);
        assertThat(params)
            .anyMatch(p -> GLUE_PROPERTY_NAME.equals(p.key())
                && "com.masrufi.framework.acceptance".equals(p.value()));
        assertThat(MsfAcceptanceSpringConfig.class.isAnnotationPresent(CucumberContextConfiguration.class)).isTrue();
        assertThat(Msf42CucumberSpringConfig.class.isAnnotationPresent(CucumberContextConfiguration.class)).isFalse();

        boolean helperHasStepAnnotations = Arrays.stream(Msf42StandaloneSteps.class.getDeclaredMethods())
            .anyMatch(m -> m.isAnnotationPresent(Given.class)
                || m.isAnnotationPresent(When.class)
                || m.isAnnotationPresent(Then.class));
        assertThat(helperHasStepAnnotations).isFalse();
    }
}
