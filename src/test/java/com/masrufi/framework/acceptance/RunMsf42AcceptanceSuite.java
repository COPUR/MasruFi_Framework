package com.masrufi.framework.acceptance;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.IncludeTags;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;

/**
 * JUnit 5 Platform Suite executing MSF-42 Murabaha profit-rate disclosure Gherkin scenarios.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features/msf/murabaha_profit_rate_disclosure.feature")
@IncludeTags("MSF-42")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.masrufi.framework.acceptance.msf42")
public class RunMsf42AcceptanceSuite {
}
