package com.masrufi.framework.acceptance.msf42;

import com.masrufi.framework.MasrufiFrameworkApplication;
import io.cucumber.spring.CucumberContextConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

@CucumberContextConfiguration
@SpringBootTest(classes = MasrufiFrameworkApplication.class)
public class Msf42CucumberSpringConfig {
}
