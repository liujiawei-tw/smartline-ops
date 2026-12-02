package com.smartlineops;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class SmartLineOpsApplication {

    public static void main(String[] args) {
        SpringApplication.run(SmartLineOpsApplication.class, args);
    }
}
