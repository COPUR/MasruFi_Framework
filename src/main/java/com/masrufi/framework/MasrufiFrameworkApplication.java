
package com.masrufi.framework;

import com.masrufi.framework.application.waterfall.PaymentWaterfallProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(PaymentWaterfallProperties.class)
public class MasrufiFrameworkApplication {

    public static void main(String[] args) {
        SpringApplication.run(MasrufiFrameworkApplication.class, args);
    }
}
