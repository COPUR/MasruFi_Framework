package com.masrufi.framework.acceptance;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;

/**
 * JUnit 5 Platform Suite executing 09_msf_39_murabaha_schedule_regeneration_outbox.feature
 * against the live Testcontainers PostgreSQL + Kafka stack.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features/msf/09_msf_39_murabaha_schedule_regeneration_outbox.feature")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.masrufi.framework.acceptance")
public class RunMurabahaScheduleRegenerationSuite {
}
