package com.masrufi.framework.acceptance;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.IncludeTags;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;

/**
 * JUnit 5 Platform Suite executing MSF-53 pre-sale asset ownership verification Gherkin scenarios.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features/msf/murabaha_asset_ownership_verification_gate.feature")
@IncludeTags("MSF-53")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.masrufi.framework.acceptance")
public class RunMsf53AcceptanceSuite {
}
