package com.masrufi.framework.acceptance;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;

/**
 * JUnit 5 Platform Suite executing 10_msf_40_murabaha_repayment_receipt_allocation.feature
 * against the live Testcontainers PostgreSQL + Kafka stack.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features/msf/10_msf_40_murabaha_repayment_receipt_allocation.feature")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.masrufi.framework.acceptance")
public class RunMurabahaRepaymentReceiptSuite {
}
