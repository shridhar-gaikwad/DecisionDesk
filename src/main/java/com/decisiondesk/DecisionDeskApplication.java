package com.decisiondesk;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DecisionDeskApplication {

    public static void main(String[] args) {
        SpringApplication.run(DecisionDeskApplication.class, args);
    }
}
